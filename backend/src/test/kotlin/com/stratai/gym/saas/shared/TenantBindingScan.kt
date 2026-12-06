package com.stratai.gym.saas.shared

import java.nio.file.Files
import java.nio.file.Path

/** Source scan backing the rule that only [TenantJpaTransactionManager] binds tenant settings. */
object TenantBindingScan {
    private const val ALLOWED = "TenantJpaTransactionManager.kt"
    private val scanned = setOf("kt", "java", "sql")
    private val binding = Regex("""set_config\s*\(|set\s+(local\s+)?app\.""", RegexOption.IGNORE_CASE)

    /** File names under [root] that set `app.*` settings; the transaction manager is the only exemption. */
    fun offenders(root: Path): List<String> {
        check(Files.isDirectory(root)) { "Source root not found: $root" }
        return Files.walk(root).use { paths ->
            paths.filter { Files.isRegularFile(it) && it.fileName.toString().substringAfterLast('.') in scanned }
                .filter { it.fileName.toString() != ALLOWED }
                .filter { binding.containsMatchIn(Files.readString(it)) }
                .map { it.fileName.toString() }
                .toList()
        }
    }

    /** `src/main` of the backend module, whether Gradle runs from the module or the repository root. */
    fun mainSources(): Path {
        val here = Path.of("").toAbsolutePath()
        return listOf(here.resolve("src/main"), here.resolve("backend/src/main")).firstOrNull(Files::isDirectory)
            ?: error("Cannot locate backend/src/main from $here")
    }
}
