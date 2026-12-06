package com.stratai.gym.saas.db

import java.sql.Connection
import java.sql.SQLException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

/** `app_user` and `member_profile`: constraints, composite tenant keys and row level security. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AppUserMigrationTest {

    private val database = MigratedDatabase()
    private lateinit var gymA: String
    private lateinit var gymB: String
    private lateinit var trainerB: String

    @BeforeAll
    fun seed() {
        database.system().use { conn ->
            gymA = insertGym(conn, "gyma")
            gymB = insertGym(conn, "gymb")
            insertUser(conn, gymA, "ana", "MEMBER", clerk = "user_ana")
            trainerB = insertUser(conn, gymB, "tomas", "TRAINER", clerk = "user_tomas")
            insertUser(conn, null, "boss", "SUPERADMIN", clerk = "user_boss")
        }
    }

    @AfterAll
    fun stop() = database.close()

    private fun insertGym(conn: Connection, code: String): String = conn.createStatement().use { st ->
        st.executeQuery(
            "insert into gym (code, name, language, timezone, valid_until) " +
                "values ('$code', 'Gym $code', 'es', 'America/Lima', date '2027-01-31') returning id",
        ).use { rs -> rs.next().let { rs.getString(1) } }
    }

    private fun insertUser(
        conn: Connection,
        gym: String?,
        username: String,
        role: String,
        clerk: String? = null,
    ): String = conn.prepareStatement(
        "insert into app_user (gym_id, clerk_user_id, username, display_name, role, status) " +
            "values (cast(? as uuid), ?, ?, ?, ?, 'ACTIVE') returning id",
    ).use { st ->
        st.setString(1, gym)
        st.setString(2, clerk)
        st.setString(3, username)
        st.setString(4, username.replaceFirstChar { it.uppercase() })
        st.setString(5, role)
        st.executeQuery().use { rs -> rs.next().let { rs.getString(1) } }
    }

    private fun insertProfile(conn: Connection, gym: String, user: String, trainer: String? = null) =
        conn.prepareStatement(
            "insert into member_profile (user_id, gym_id, trainer_id, membership_valid_until) " +
                "values (cast(? as uuid), cast(? as uuid), cast(? as uuid), date '2027-01-31')",
        ).use { st ->
            st.setString(1, user)
            st.setString(2, gym)
            st.setString(3, trainer)
            st.executeUpdate()
        }

    private fun <T> asApp(gymId: String? = null, role: String? = null, block: (Connection) -> T): T =
        database.app().use { conn ->
            conn.autoCommit = false
            try {
                gymId?.let { conn.setting("app.gym_id", it) }
                role?.let { conn.setting("app.role", it) }
                block(conn)
            } finally {
                conn.rollback()
            }
        }

    private fun Connection.setting(name: String, value: String) =
        prepareStatement("select set_config(?, ?, true)").use {
            it.setString(1, name)
            it.setString(2, value)
            it.execute()
        }

    private fun Connection.usernames(): List<String> = createStatement().use { st ->
        st.executeQuery("select username from app_user order by username").use { rs ->
            generateSequence { if (rs.next()) rs.getString(1) else null }.toList()
        }
    }

    private fun rejected(block: (Connection) -> Unit) = assertFailsWith<SQLException> {
        database.system().use { conn ->
            conn.autoCommit = false
            try {
                block(conn)
            } finally {
                conn.rollback()
            }
        }
    }

    @Test
    fun `a superadmin must have no gym and every other role must have one`() {
        rejected { insertUser(it, gymA, "root", "SUPERADMIN") }
        rejected { insertUser(it, null, "orphan", "TRAINER") }
        rejected { insertUser(it, null, "orphan", "MEMBER") }
    }

    @Test
    fun `role status and username format are validated`() {
        rejected { insertUser(it, gymA, "badrole", "OWNER") }
        rejected { insertUser(it, gymA, "Upper", "MEMBER") }
        rejected { insertUser(it, gymA, "ab", "MEMBER") }
        rejected { insertUser(it, gymA, "has_underscore", "MEMBER") }
    }

    @Test
    fun `username is unique per gym but may repeat across gyms`() {
        rejected { insertUser(it, gymA, "ana", "MEMBER") }
        database.system().use { conn ->
            conn.autoCommit = false
            try {
                insertUser(conn, gymB, "ana", "MEMBER")
            } finally {
                conn.rollback()
            }
        }
    }

    @Test
    fun `clerk user id is unique across the platform`() {
        rejected { insertUser(it, gymB, "other", "MEMBER", clerk = "user_ana") }
    }

    @Test
    fun `a member profile cannot point at a trainer of another gym`() {
        rejected {
            val member = insertUser(it, gymA, "mia", "MEMBER")
            insertProfile(it, gymA, member, trainer = trainerB)
        }
    }

    @Test
    fun `a member profile must carry the gym of its user`() {
        rejected {
            val member = insertUser(it, gymA, "mia", "MEMBER")
            insertProfile(it, gymB, member)
        }
    }

    @Test
    fun `a member profile with a same gym trainer is accepted`() {
        database.system().use { conn ->
            conn.autoCommit = false
            try {
                val trainer = insertUser(conn, gymA, "tina", "TRAINER")
                val member = insertUser(conn, gymA, "mia", "MEMBER")
                insertProfile(conn, gymA, member, trainer)
            } finally {
                conn.rollback()
            }
        }
    }

    @Test
    fun `both tables enable and force row level security`() {
        database.owner().use { conn ->
            conn.createStatement().use { st ->
                st.executeQuery(
                    "select relname, relrowsecurity, relforcerowsecurity from pg_class " +
                        "where relname in ('app_user', 'member_profile') order by relname",
                ).use { rs ->
                    val rows = generateSequence { if (rs.next()) Triple(rs.getString(1), rs.getBoolean(2), rs.getBoolean(3)) else null }.toList()
                    assertEquals(
                        listOf(Triple("app_user", true, true), Triple("member_profile", true, true)),
                        rows,
                    )
                }
            }
        }
    }

    @Test
    fun `gym_app sees no users without a tenant and only its own users with one`() {
        assertEquals(emptyList(), asApp { it.usernames() })
        assertEquals(listOf("ana"), asApp(gymId = gymA) { it.usernames() })
        assertEquals(listOf("tomas"), asApp(gymId = gymB) { it.usernames() })
    }

    @Test
    fun `platform roles see every user including the superadmin`() {
        assertEquals(listOf("ana", "boss", "tomas"), asApp(role = "SYSTEM") { it.usernames() })
        assertEquals(listOf("ana", "boss", "tomas"), asApp(role = "SUPERADMIN") { it.usernames() })
    }

    @Test
    fun `a gym scoped session cannot insert a user into another gym`() {
        assertFailsWith<SQLException> {
            asApp(gymId = gymA) { insertUser(it, gymB, "intruder", "MEMBER") }
        }
    }
}
