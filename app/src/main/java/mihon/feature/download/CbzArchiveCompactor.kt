package mihon.feature.download

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import mihon.feature.chapter.ChapterNumberNormalizer
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@Serializable
data class CbzArchiveMeta(
    val schemaVersion: Int = 1,
    val seriesTitle: String,
    val chapterTitle: String,
    val chapterNumber: Double? = null,
    val volume: Int? = null,
    val sourceName: String? = null,
    val sourceId: Long? = null,
    val chapterUrl: String? = null,
    val workId: String? = null,
    val canonicalTags: List<String> = emptyList(),
    val pageCount: Int = 0,
)

data class CompactionResult(
    val sourceDir: File,
    val cbzFile: File,
    val pageCount: Int,
    val deletedSource: Boolean,
)

data class BatchCompactionSummary(
    val compactedCount: Int,
    val skippedExistingCount: Int,
    val failedCount: Int,
    val cleanedOrphanParts: Int,
    val deletedSourceFolders: Boolean,
)

/**
 * Crash-safe atomic loose-folder -> `.cbz` compactor matching `msync-core::msync-migrate` (issue #25).
 *
 * Guarantees:
 * 1. Keeps zero-copy dual-read: existing loose folders remain untouched unless `deleteSource == true`
 *    AND verification + atomic rename succeeded.
 * 2. Writes images in natural page order alongside XML-escaped `ComicInfo.xml` and `msync.json`
 *    into `<Chapter>.cbz.part`.
 * 3. Re-opens `<Chapter>.cbz.part` via [ZipFile] to verify exact entry count, required metadata files,
 *    and CRC32 integrity of every archived entry.
 * 4. Atomically renames `.cbz.part` -> `.cbz`.
 * 5. Strictly skips symlinks and rejects path-traversal entry names (`..`, `/`, `\`).
 */
object CbzArchiveCompactor {

    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "avif", "bmp", "jxl")
    private val NATURAL_CHUNK_REGEX = Regex("""(\d+|\D+)""")
    private val compactJson = Json {
        encodeDefaults = true
        prettyPrint = true
    }

    fun compactChapterFolder(
        sourceDir: File,
        targetCbz: File,
        meta: CbzArchiveMeta,
        deleteSource: Boolean = false,
        simulateInterruptBeforeRename: Boolean = false,
    ): CompactionResult {
        require(sourceDir.isDirectory) { "Source path is not a directory: ${sourceDir.path}" }
        require(!Files.isSymbolicLink(sourceDir.toPath())) {
            "Refusing to compact symlink directory: ${sourceDir.path}"
        }

        val imageFiles = listLooseImages(sourceDir)
        require(imageFiles.isNotEmpty()) { "No loose image pages found in ${sourceDir.path}" }

        val partFile = File(targetCbz.parentFile, "${targetCbz.name}.part")
        if (partFile.exists()) {
            partFile.delete()
        }

        val enrichedMeta = meta.copy(pageCount = imageFiles.size)
        val comicInfoBytes = buildComicInfoXml(enrichedMeta).toByteArray(Charsets.UTF_8)
        val msyncJsonBytes = compactJson
            .encodeToString(CbzArchiveMeta.serializer(), enrichedMeta)
            .toByteArray(Charsets.UTF_8)

        val expectedEntryNames = linkedSetOf<String>()
        var success = false
        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(partFile))).use { zos ->
                // Store images uncompressed (STORED) or lightly deflated; STORED is fast & standard for JPEG/WebP/PNG.
                imageFiles.forEachIndexed { idx, imgFile ->
                    val ext = imgFile.extension.lowercase().ifBlank { "jpg" }
                    val safeName = "%04d.%s".format(java.util.Locale.ROOT, idx + 1, sanitizeEntrySegment(ext))
                    validateZipEntryName(safeName)
                    writeStoredEntry(zos, safeName, imgFile.readBytes())
                    expectedEntryNames += safeName
                }

                validateZipEntryName("ComicInfo.xml")
                writeStoredEntry(zos, "ComicInfo.xml", comicInfoBytes)
                expectedEntryNames += "ComicInfo.xml"

                validateZipEntryName("msync.json")
                writeStoredEntry(zos, "msync.json", msyncJsonBytes)
                expectedEntryNames += "msync.json"
            }

            if (simulateInterruptBeforeRename) {
                throw IOException("Simulated crash before atomic rename")
            }

            verifyArchiveIntegrity(partFile, expectedEntryNames)

            Files.move(
                partFile.toPath(),
                targetCbz.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
            success = true
        } catch (e: UnsupportedOperationException) {
            // Fallback if underlying filesystem does not support ATOMIC_MOVE
            verifyArchiveIntegrity(partFile, expectedEntryNames)
            Files.move(partFile.toPath(), targetCbz.toPath(), StandardCopyOption.REPLACE_EXISTING)
            success = true
        } finally {
            if (!success && !simulateInterruptBeforeRename && partFile.exists()) {
                partFile.delete()
            }
        }

        val deleted = if (deleteSource && targetCbz.isFile) {
            sourceDir.deleteRecursively()
        } else {
            false
        }

        return CompactionResult(
            sourceDir = sourceDir,
            cbzFile = targetCbz,
            pageCount = imageFiles.size,
            deletedSource = deleted,
        )
    }

    /**
     * Scans a Mihon download root (`<root>/<source>/<manga>/<chapter>/`) and compacts all loose chapter
     * folders into sibling `.cbz` archives.
     */
    fun compactDownloadsTree(
        rootDir: File,
        deleteSource: Boolean = false,
    ): BatchCompactionSummary {
        if (!rootDir.isDirectory || Files.isSymbolicLink(rootDir.toPath())) {
            return BatchCompactionSummary(0, 0, 0, 0, deleteSource)
        }
        val cleaned = cleanupOrphanPartFiles(rootDir)
        val looseDirs = mutableListOf<File>()
        collectLooseChapterDirs(rootDir, looseDirs)

        var compacted = 0
        var skipped = 0
        var failed = 0

        for (dir in looseDirs) {
            val chapterTitle = dir.name
            val mangaDir = dir.parentFile
            val sourceDir = mangaDir?.parentFile
            val seriesTitle = mangaDir?.name ?: chapterTitle
            val sourceName = sourceDir?.name
            val targetCbz = File(mangaDir ?: dir.parentFile, "$chapterTitle.cbz")
            if (targetCbz.exists()) {
                if (deleteSource) {
                    val looseCount = listLooseImages(dir).size
                    val verifiedExisting = runCatching {
                        verifyExistingArchiveHasImages(targetCbz, looseCount)
                    }.isSuccess
                    if (verifiedExisting && dir.deleteRecursively()) {
                        compacted++
                    } else {
                        failed++
                    }
                } else {
                    skipped++
                }
                continue
            }
            val parsed = ChapterNumberNormalizer.parse(chapterTitle, mangaTitle = seriesTitle)
            val meta = CbzArchiveMeta(
                seriesTitle = seriesTitle,
                chapterTitle = chapterTitle,
                chapterNumber = parsed.number,
                volume = parsed.volume,
                sourceName = sourceName,
            )
            runCatching {
                compactChapterFolder(dir, targetCbz, meta, deleteSource = deleteSource)
            }.onSuccess { result ->
                if (deleteSource && !result.deletedSource) {
                    failed++
                } else {
                    compacted++
                }
            }.onFailure {
                failed++
            }
        }

        return BatchCompactionSummary(
            compactedCount = compacted,
            skippedExistingCount = skipped,
            failedCount = failed,
            cleanedOrphanParts = cleaned,
            deletedSourceFolders = deleteSource,
        )
    }

    /**
     * Removes orphaned `.cbz.part` files left behind by interrupted compaction runs without touching
     * any `.cbz` archive or loose image folder.
     */
    fun cleanupOrphanPartFiles(rootDir: File): Int {
        if (!rootDir.isDirectory || Files.isSymbolicLink(rootDir.toPath())) return 0
        var removed = 0
        fun walk(dir: File) {
            val children = dir.listFiles() ?: return
            for (child in children) {
                if (Files.isSymbolicLink(child.toPath())) continue
                if (child.isDirectory) {
                    walk(child)
                } else if (child.isFile && child.name.endsWith(".cbz.part", ignoreCase = true)) {
                    if (child.delete()) removed++
                }
            }
        }
        walk(rootDir)
        return removed
    }

    internal fun buildComicInfoXml(meta: CbzArchiveMeta): String = buildString {
        appendLine("""<?xml version="1.0" encoding="utf-8"?>""")
        appendLine(
            """<ComicInfo xmlns:xsd="http://www.w3.org/2001/XMLSchema" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">""",
        )
        appendLine("  <Series>${escapeXml(meta.seriesTitle)}</Series>")
        appendLine("  <Title>${escapeXml(meta.chapterTitle)}</Title>")
        meta.chapterNumber?.let { num ->
            val formatted = "%.3f".format(java.util.Locale.ROOT, num).trimEnd('0').trimEnd('.')
            appendLine("  <Number>${escapeXml(formatted)}</Number>")
        }
        meta.volume?.let { vol ->
            appendLine("  <Volume>$vol</Volume>")
        }
        if (meta.canonicalTags.isNotEmpty()) {
            appendLine("  <Genre>${escapeXml(meta.canonicalTags.joinToString(", "))}</Genre>")
        }
        appendLine("  <PageCount>${meta.pageCount}</PageCount>")
        appendLine("</ComicInfo>")
    }

    internal fun escapeXml(input: String): String = buildString(input.length) {
        for (ch in input) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> if (ch >= ' ' || ch == '\n' || ch == '\r' || ch == '\t') append(ch)
            }
        }
    }

    internal fun validateZipEntryName(name: String) {
        require(name.isNotBlank()) { "Zip entry name cannot be blank" }
        require(!name.startsWith("/") && !name.startsWith("\\")) { "Zip entry cannot be absolute: $name" }
        require('\\' !in name && !name.contains("..")) { "Zip entry path traversal rejected: $name" }
    }

    private fun sanitizeEntrySegment(raw: String): String =
        raw.filter { it in 'a'..'z' || it in '0'..'9' }.ifBlank { "jpg" }

    private fun writeStoredEntry(zos: ZipOutputStream, name: String, data: ByteArray) {
        val crc = CRC32().apply { update(data) }.value
        val entry = ZipEntry(name).apply {
            method = ZipEntry.STORED
            size = data.size.toLong()
            compressedSize = data.size.toLong()
            this.crc = crc
        }
        zos.putNextEntry(entry)
        zos.write(data)
        zos.closeEntry()
    }

    private fun verifyArchiveIntegrity(archiveFile: File, expectedNames: Set<String>) {
        ZipFile(archiveFile).use { zip ->
            val foundNames = linkedSetOf<String>()
            val entries = zip.entries()
            val buf = ByteArray(16 * 1024)
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                validateZipEntryName(entry.name)
                foundNames += entry.name
                val crc = CRC32()
                zip.getInputStream(entry).use { input ->
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        crc.update(buf, 0, read)
                    }
                }
                if (entry.crc != -1L && crc.value != entry.crc) {
                    throw IOException("CRC32 mismatch for ${entry.name}")
                }
            }
            if (foundNames != expectedNames) {
                throw IOException(
                    "Archive entry verification failed: expected ${expectedNames.size}, found ${foundNames.size}",
                )
            }
        }
    }

    private fun verifyExistingArchiveHasImages(archiveFile: File, expectedImageCount: Int) {
        require(expectedImageCount > 0) { "No loose images to match against existing archive" }
        ZipFile(archiveFile).use { zip ->
            var imageCount = 0
            val buf = ByteArray(16 * 1024)
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                validateZipEntryName(entry.name)
                val ext = entry.name.substringAfterLast('.', "").lowercase()
                if (!entry.isDirectory && ext in IMAGE_EXTENSIONS) {
                    imageCount++
                }
                val crc = CRC32()
                zip.getInputStream(entry).use { input ->
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        crc.update(buf, 0, read)
                    }
                }
                if (entry.crc != -1L && crc.value != entry.crc) {
                    throw IOException("CRC32 mismatch for ${entry.name}")
                }
            }
            if (imageCount < expectedImageCount) {
                throw IOException("Existing CBZ has $imageCount images, expected at least $expectedImageCount")
            }
        }
    }

    private fun listLooseImages(dir: File): List<File> {
        val files = dir.listFiles() ?: return emptyList()
        return files
            .filter { file ->
                !file.name.startsWith(".") &&
                    !Files.isSymbolicLink(file.toPath()) &&
                    file.isFile &&
                    file.extension.lowercase() in IMAGE_EXTENSIONS
            }
            .sortedWith { a, b -> compareNatural(a.name, b.name) }
    }

    private fun collectLooseChapterDirs(dir: File, out: MutableList<File>) {
        // Never touch in-progress download staging directories (<chapter>_tmp).
        if (dir.name.endsWith("_tmp", ignoreCase = true)) return
        val children = dir.listFiles() ?: return
        var hasImages = false
        val subdirs = mutableListOf<File>()
        for (child in children) {
            if (child.name.startsWith(".") || Files.isSymbolicLink(child.toPath())) continue
            if (child.isDirectory) {
                if (!child.name.endsWith("_tmp", ignoreCase = true)) {
                    subdirs += child
                }
            } else if (child.isFile && child.extension.lowercase() in IMAGE_EXTENSIONS) {
                hasImages = true
            }
        }
        // Only treat leaf directories as chapter directories so a manga folder containing cover.jpg
        // alongside chapter subdirectories is never mistaken for a chapter and deleted recursively.
        if (hasImages && subdirs.isEmpty()) {
            out += dir
        }
        subdirs.sortedBy { it.name }.forEach { collectLooseChapterDirs(it, out) }
    }

    internal fun compareNatural(a: String, b: String): Int {
        val chunksA = NATURAL_CHUNK_REGEX.findAll(a.lowercase()).map { it.value }.toList()
        val chunksB = NATURAL_CHUNK_REGEX.findAll(b.lowercase()).map { it.value }.toList()
        val minLen = minOf(chunksA.size, chunksB.size)
        for (i in 0 until minLen) {
            val ca = chunksA[i]
            val cb = chunksB[i]
            val na = ca.toBigIntegerOrNull()
            val nb = cb.toBigIntegerOrNull()
            val cmp = if (na != null && nb != null) {
                na.compareTo(nb)
            } else {
                ca.compareTo(cb)
            }
            if (cmp != 0) return cmp
        }
        return chunksA.size.compareTo(chunksB.size)
    }
}
