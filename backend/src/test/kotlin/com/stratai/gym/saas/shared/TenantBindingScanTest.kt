package com.stratai.gym.saas.shared

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** Proves the guard that only [TenantJpaTransactionManager] may bind tenant settings to Postgres. */
class TenantBindingScanTest {

    @TempDir
    lateinit var root: Path

    private fun write(name: String, text: String) {
        val file = root.resolve(name)
        file.parent.createDirectories()
        file.writeText(text)
    }

    @Test
    fun `flags set_config in kotlin java and sql sources regardless of case or spacing`() {
        write("a/Bad.kt", "val q = \"select set_config('app.gym_id', ?, true)\"")
        write("a/Bad.java", "String q = \"SELECT SET_CONFIG ('app.role', ?, true)\";")
        write("db/bad.sql", "select Set_Config('app.gym_id', '', false);")

        assertEquals(setOf("a/Bad.kt", "a/Bad.java", "db/bad.sql"), TenantBindingScan.offenders(root).toSet())
    }

    @Test
    fun `flags yaml and properties configuration such as a connection init sql`() {
        write("resources/application.yml", "spring:\n  datasource:\n    hikari:\n      connection-init-sql: set app.role = 'SYSTEM'")
        write("resources/application.yaml", "init: \"select set_config('app.gym_id', 'x', false)\"")
        write("resources/application.properties", "spring.datasource.hikari.connection-init-sql=SET app.gym_id = 'x'")

        assertEquals(
            setOf("resources/application.yml", "resources/application.yaml", "resources/application.properties"),
            TenantBindingScan.offenders(root).toSet(),
        )
    }

    @Test
    fun `flags SET and SET LOCAL of app settings`() {
        write("db/one.sql", "SET LOCAL app.gym_id = 'x';")
        write("db/two.sql", "set   app.role = 'SYSTEM';")

        assertEquals(setOf("db/one.sql", "db/two.sql"), TenantBindingScan.offenders(root).toSet())
    }

    @Test
    fun `ignores unrelated sources and the tenant transaction manager itself`() {
        write("a/Fine.kt", "val x = \"select current_setting('app.gym_id', true)\"")
        write("db/fine.sql", "create table t (id uuid); -- sets nothing")
        write("a/notes.txt", "set_config(")
        write("shared/TenantJpaTransactionManager.kt", "select set_config('app.gym_id', ?, true)")

        assertTrue(TenantBindingScan.offenders(root).isEmpty())
    }

    @Test
    fun `fails loudly when the source root does not exist instead of passing vacuously`() {
        assertFailsWith<IllegalStateException> { TenantBindingScan.offenders(root.resolve("missing")) }
    }

    @Test
    fun `resolves the production source root from the module or repository directory`() {
        val main = TenantBindingScan.mainSources()

        assertTrue(Files.isDirectory(main.resolve("kotlin")), "resolved $main")
        assertEquals(emptyList(), TenantBindingScan.offenders(main))
    }
}
