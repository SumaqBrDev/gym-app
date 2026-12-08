package com.stratai.gym.saas.db

import com.stratai.gym.saas.db.TestRoles.OWNER_PASSWORD
import com.stratai.gym.saas.db.TestRoles.OWNER_USER
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLWarning
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Test
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName

/**
 * V17 rewrites the 60 starter descriptions (exercise-catalog: Exercise description). It rewrites a row only while it still
 * holds the V10 text, so a description a SUPERADMIN edited is never overwritten, and running it twice changes nothing.
 */
class ExerciseDescriptionMigrationTest {

    private val migrationScript = "db/migration/V17__exercise_descriptions.sql"
    private val locales = listOf("es", "en", "pt-BR")

    private fun container() = PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"))
        .withUsername(TestRoles.BOOTSTRAP_USER)
        .withPassword(TestRoles.BOOTSTRAP_PASSWORD)
        .withDatabaseName("gym")
        .apply { start() }

    private fun flyway(container: PostgreSQLContainer, target: String) = Flyway.configure()
        .dataSource(container.jdbcUrl, OWNER_USER, OWNER_PASSWORD)
        .target(target)
        .load()

    private fun system(container: PostgreSQLContainer): Connection =
        DriverManager.getConnection(container.jdbcUrl, OWNER_USER, OWNER_PASSWORD).also { conn ->
            conn.prepareStatement("select set_config('app.role', 'SYSTEM', false)").use { it.execute() }
        }

    /** Every global description keyed by locale and English-equivalent exercise id, in a stable order. */
    private fun globalDescriptions(conn: Connection): List<Triple<String, String, String>> =
        conn.createStatement().use { st ->
            st.executeQuery(
                "select t.locale, t.name, t.description from exercise_translation t join exercise e on e.id = t.exercise_id " +
                    "where e.gym_id is null order by t.locale, t.name",
            ).use { rs ->
                buildList { while (rs.next()) add(Triple(rs.getString(1), rs.getString(2), rs.getString(3))) }
            }
        }

    private fun description(conn: Connection, locale: String, name: String): String =
        conn.prepareStatement(
            "select t.description from exercise_translation t join exercise e on e.id = t.exercise_id " +
                "where e.gym_id is null and t.locale = ? and t.name = ?",
        ).use { ps ->
            ps.setString(1, locale)
            ps.setString(2, name)
            ps.executeQuery().use { rs -> rs.next().let { rs.getString(1) } }
        }

    /** Runs the V17 script by hand in one transaction (as Flyway does) and returns its NOTICE text. */
    private fun runScript(container: PostgreSQLContainer): String {
        val sql = checkNotNull(javaClass.classLoader.getResource(migrationScript)) { "$migrationScript is missing" }.readText()
        DriverManager.getConnection(container.jdbcUrl, OWNER_USER, OWNER_PASSWORD).use { conn ->
            conn.autoCommit = false
            val notices = mutableListOf<String>()
            conn.createStatement().use { st ->
                st.execute(sql)
                var warning: SQLWarning? = st.warnings
                while (warning != null) {
                    notices += warning.message.orEmpty()
                    warning = warning.nextWarning
                }
            }
            conn.commit()
            return notices.joinToString("\n")
        }
    }

    private fun forcesRowLevelSecurity(conn: Connection, table: String): Boolean =
        conn.createStatement().use { st ->
            st.executeQuery("select relforcerowsecurity from pg_class where relname = '$table'").use { rs -> rs.next().let { rs.getBoolean(1) } }
        }

    @Test
    fun `every seeded description is original text of at most 200 words and 2000 characters in all three locales`() {
        container().use { c ->
            TestRoles.provisionOwner(c)
            flyway(c, "16").migrate()
            val original = system(c).use { globalDescriptions(it) }.map { it.third }.toSet()

            flyway(c, "latest").migrate()

            system(c).use { conn ->
                val rows = globalDescriptions(conn)
                assertEquals(60, rows.size)
                assertEquals(locales.sorted(), rows.map { it.first }.distinct().sorted())
                rows.forEach { (locale, name, text) ->
                    val where = "$locale / $name"
                    assertFalse(text in original, "$where still holds the V10 text")
                    assertTrue(text.trim().split(Regex("\\s+")).size <= 200, "$where has more than 200 words")
                    assertTrue(text.length <= 2000, "$where has more than 2000 characters")
                    assertTrue(text.contains("\n\n"), "$where is not split into paragraphs")
                    assertFalse(text.contains(Regex("[<>*#`|]")) || text.contains(Regex("(?m)^\\s*[-•]\\s")), "$where contains markup")
                    assertEquals(text.trim(), text, "$where has leading or trailing whitespace")
                }
                assertTrue(forcesRowLevelSecurity(conn, "exercise"))
                assertTrue(forcesRowLevelSecurity(conn, "exercise_translation"))
            }
        }
    }

    @Test
    fun `rewrites the untouched rows and skips the one a superadmin edited`() {
        container().use { c ->
            TestRoles.provisionOwner(c)
            flyway(c, "16").migrate()
            system(c).use { conn ->
                conn.createStatement().use {
                    it.execute(
                        "update exercise_translation set description = 'Edited by the superadmin' where locale = 'en' and name = 'Bench press' " +
                            "and exercise_id in (select id from exercise where gym_id is null)",
                    )
                }
            }

            val notice = runScript(c)

            assertTrue(notice.contains("rewritten: 59, skipped (edited or unmatched): 1"), notice)
            system(c).use { conn ->
                assertEquals("Edited by the superadmin", description(conn, "en", "Bench press"))
                assertTrue(description(conn, "es", "Press de banca").contains("\n\n"))
                assertTrue(description(conn, "en", "Plank").contains("\n\n"))
                assertTrue(forcesRowLevelSecurity(conn, "exercise"))
                assertTrue(forcesRowLevelSecurity(conn, "exercise_translation"))
            }
        }
    }

    private fun assertThreeRowsSkippedFor(enName: String, setup: (Connection) -> Unit) {
        container().use { c ->
            TestRoles.provisionOwner(c)
            flyway(c, "16").migrate()
            system(c).use(setup)

            val notice = runScript(c)

            assertTrue(notice.contains("rewritten: 57, skipped (edited or unmatched): 3"), notice)
            locales.forEach { locale -> assertTrue(notice.contains("skipped en_name=$enName locale=$locale"), notice) }
            system(c).use { conn -> assertTrue(description(conn, "en", "Steady run").contains("\n\n")) }
        }
    }

    @Test
    fun `skips and names the three rows of an exercise whose english name was renamed`() =
        assertThreeRowsSkippedFor("Plank") { conn ->
            conn.createStatement().use { it.execute("update exercise_translation set name = 'Forearm plank' where locale = 'en' and name = 'Plank'") }
        }

    @Test
    fun `skips and names the three rows of an archived exercise`() =
        assertThreeRowsSkippedFor("Crunch") { conn ->
            conn.createStatement().use {
                it.execute("update exercise set archived_at = now() where id in (select exercise_id from exercise_translation where locale = 'en' and name = 'Crunch')")
            }
        }

    @Test
    fun `running the script a second time changes nothing`() {
        container().use { c ->
            TestRoles.provisionOwner(c)
            flyway(c, "latest").migrate()
            val first = system(c).use { globalDescriptions(it) }

            val notice = runScript(c)

            assertTrue(notice.contains("rewritten: 0, skipped (edited or unmatched): 60"), notice)
            assertEquals(first, system(c).use { globalDescriptions(it) })
        }
    }
}
