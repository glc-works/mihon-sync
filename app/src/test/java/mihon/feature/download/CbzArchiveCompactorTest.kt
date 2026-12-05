package mihon.feature.download

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipFile

class CbzArchiveCompactorTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `compacts loose folder in natural page order with XML-escaped ComicInfo and msync json`(
        @TempDir tempDir: File,
    ) {
        val chapterDir = File(tempDir, "Source/Solo & Leveling/Ch. 12.5").apply { mkdirs() }
        File(chapterDir, "page_10.jpg").writeBytes(byteArrayOf(10, 10, 10))
        File(chapterDir, "page_2.jpg").writeBytes(byteArrayOf(2, 2))
        File(chapterDir, "page_1.jpg").writeBytes(byteArrayOf(1))
        File(chapterDir, ".nomedia").writeText("")

        val targetCbz = File(chapterDir.parentFile, "Ch. 12.5.cbz")
        val meta = CbzArchiveMeta(
            seriesTitle = "Solo & <Leveling> \"Test\"",
            chapterTitle = "Ch. 12.5",
            chapterNumber = 12.5,
            volume = 2,
            sourceName = "Source",
            canonicalTags = listOf("action", "fantasy"),
        )

        val result = CbzArchiveCompactor.compactChapterFolder(
            sourceDir = chapterDir,
            targetCbz = targetCbz,
            meta = meta,
            deleteSource = false,
        )

        assertEquals(3, result.pageCount)
        assertFalse(result.deletedSource)
        assertTrue(chapterDir.isDirectory, "Loose folder must remain untouched when deleteSource=false")
        assertTrue(targetCbz.isFile)
        assertFalse(File(targetCbz.parentFile, "${targetCbz.name}.part").exists())

        ZipFile(targetCbz).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toList()
            assertEquals(listOf("0001.jpg", "0002.jpg", "0003.jpg", "ComicInfo.xml", "msync.json"), names)

            // Verify natural page ordering: page_1 (len 1), page_2 (len 2), page_10 (len 3)
            assertEquals(1, zip.getInputStream(zip.getEntry("0001.jpg")).readBytes().size)
            assertEquals(2, zip.getInputStream(zip.getEntry("0002.jpg")).readBytes().size)
            assertEquals(3, zip.getInputStream(zip.getEntry("0003.jpg")).readBytes().size)

            val comicInfo = zip.getInputStream(zip.getEntry("ComicInfo.xml")).bufferedReader().readText()
            assertTrue(comicInfo.contains("<Series>Solo &amp; &lt;Leveling&gt; &quot;Test&quot;</Series>"))
            assertTrue(comicInfo.contains("<Number>12.5</Number>"))
            assertTrue(comicInfo.contains("<Volume>2</Volume>"))
            assertTrue(comicInfo.contains("<PageCount>3</PageCount>"))

            val msyncRaw = zip.getInputStream(zip.getEntry("msync.json")).bufferedReader().readText()
            val decoded = json.decodeFromString(CbzArchiveMeta.serializer(), msyncRaw)
            assertEquals(3, decoded.pageCount)
            assertEquals(12.5, decoded.chapterNumber)
        }
    }

    @Test
    fun `interrupted compaction leaves cleanable part file and never deletes original loose images`(
        @TempDir tempDir: File,
    ) {
        val chapterDir = File(tempDir, "Ch. 1").apply { mkdirs() }
        val page1 = File(chapterDir, "001.jpg").apply { writeBytes(byteArrayOf(7, 8, 9)) }
        val targetCbz = File(tempDir, "Ch. 1.cbz")

        assertThrows(IOException::class.java) {
            CbzArchiveCompactor.compactChapterFolder(
                sourceDir = chapterDir,
                targetCbz = targetCbz,
                meta = CbzArchiveMeta(seriesTitle = "Test", chapterTitle = "Ch. 1"),
                deleteSource = true,
                simulateInterruptBeforeRename = true,
            )
        }

        assertFalse(targetCbz.exists(), "Incomplete archive must not appear at final .cbz path")
        assertTrue(File(tempDir, "Ch. 1.cbz.part").exists())
        assertTrue(page1.isFile, "Original loose images must never be deleted on crash")

        val cleaned = CbzArchiveCompactor.cleanupOrphanPartFiles(tempDir)
        assertEquals(1, cleaned)
        assertTrue(page1.isFile)
    }

    @Test
    fun `rejects zip-slip traversal entry names and skips symlinks`(@TempDir tempDir: File) {
        assertThrows(IllegalArgumentException::class.java) {
            CbzArchiveCompactor.validateZipEntryName("../evil.txt")
        }
        assertThrows(IllegalArgumentException::class.java) {
            CbzArchiveCompactor.validateZipEntryName("/etc/passwd")
        }
        assertThrows(IllegalArgumentException::class.java) {
            CbzArchiveCompactor.validateZipEntryName("a\\b.jpg")
        }

        val secret = File(tempDir, "secret.jpg").apply { writeBytes(byteArrayOf(99)) }
        val chapterDir = File(tempDir, "Manga/Ch. 2").apply { mkdirs() }
        File(chapterDir, "001.jpg").writeBytes(byteArrayOf(1))
        Files.createSymbolicLink(File(chapterDir, "002.jpg").toPath(), secret.toPath())

        val targetCbz = File(chapterDir.parentFile, "Ch. 2.cbz")
        val res = CbzArchiveCompactor.compactChapterFolder(
            sourceDir = chapterDir,
            targetCbz = targetCbz,
            meta = CbzArchiveMeta(seriesTitle = "Manga", chapterTitle = "Ch. 2"),
            deleteSource = true,
        )
        assertEquals(1, res.pageCount, "Symlink image must be skipped")
        assertTrue(res.deletedSource)
        assertTrue(secret.isFile, "Symlink target outside folder must remain untouched")
    }

    @Test
    fun `skips parent manga directory with cover image and skips active _tmp staging folders`(@TempDir tempDir: File) {
        val mangaDir = File(tempDir, "Source/One Piece").apply { mkdirs() }
        val cover = File(mangaDir, "cover.jpg").apply { writeBytes(byteArrayOf(5, 5)) }
        val ch1 = File(mangaDir, "Ch. 1").apply { mkdirs() }
        File(ch1, "001.jpg").writeBytes(byteArrayOf(1, 2))
        val activeTmp = File(mangaDir, "Ch. 2_tmp").apply { mkdirs() }
        val tmpPage = File(activeTmp, "001.jpg").apply { writeBytes(byteArrayOf(3, 4)) }

        val summary = CbzArchiveCompactor.compactDownloadsTree(tempDir, deleteSource = true)
        assertEquals(1, summary.compactedCount)
        assertEquals(0, summary.failedCount)
        assertTrue(File(mangaDir, "Ch. 1.cbz").isFile, "Completed leaf chapter must be compacted")
        assertFalse(ch1.exists(), "Completed leaf chapter folder deleted when deleteSource=true")
        assertTrue(cover.isFile, "Parent manga folder with cover.jpg must NEVER be deleted")
        assertTrue(tmpPage.isFile, "Active _tmp download staging folder must NEVER be touched")
    }
}
