package mihon.feature.common

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Guardrail against nested unbounded vertical scroll containers inside screens hosted by
 * [tachiyomi.presentation.core.screens.InfoScreen] (which already provides vertical scrolling).
 *
 * Putting `Modifier.verticalScroll(...)` or a vertically scrolling lazy list directly inside an
 * onboarding step or crash screen passes compilation and JVM unit tests, then crashes Compose at
 * runtime with `IllegalStateException: Vertically scrollable component was measured with an
 * infinity maximum height constraints`.
 */
class ComposeLayoutIntegrityTest {

    private val forbiddenNestedVerticalScrollPatterns = listOf(
        ".verticalScroll(",
        "LazyColumn(",
        "LazyVerticalGrid(",
        "LazyVerticalStaggeredGrid(",
    )

    @Test
    fun `InfoScreen children do not declare nested unbounded vertical scroll containers`() {
        val projectRoot = locateAppModuleRoot()
        val onboardingDir = File(projectRoot, "src/main/java/eu/kanade/presentation/more/onboarding")
        val crashScreen = File(projectRoot, "src/main/java/eu/kanade/presentation/crash/CrashScreen.kt")

        val filesToCheck = buildList {
            onboardingDir.listFiles { file -> file.extension == "kt" }?.let { addAll(it) }
            if (crashScreen.isFile) add(crashScreen)
        }
        assertTrue(filesToCheck.isNotEmpty(), "Expected InfoScreen child sources under $onboardingDir")

        val violations = mutableListOf<String>()
        for (file in filesToCheck) {
            val code = stripLineComments(file.readText())
            for (pattern in forbiddenNestedVerticalScrollPatterns) {
                if (pattern in code) {
                    violations += "${file.name} contains forbidden nested scroll `$pattern`"
                }
            }
        }

        assertTrue(
            violations.isEmpty(),
            "Nested vertical scroll inside InfoScreen will crash Compose at runtime:\n${violations.joinToString("\n")}",
        )
    }

    private fun stripLineComments(source: String): String =
        source.lineSequence()
            .map { line -> line.substringBefore("//") }
            .joinToString("\n")

    private fun locateAppModuleRoot(): File {
        val cwd = File(System.getProperty("user.dir") ?: ".")
        return when {
            File(cwd, "src/main/java/eu/kanade/presentation/more/onboarding").isDirectory -> cwd
            File(cwd, "app/src/main/java/eu/kanade/presentation/more/onboarding").isDirectory -> File(cwd, "app")
            else -> error("Cannot locate app module root from ${cwd.absolutePath}")
        }
    }
}
