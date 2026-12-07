package com.stratai.gym.saas.db

import java.sql.Connection
import java.sql.SQLException
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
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
    private lateinit var memberA: String
    private lateinit var memberB: String

    @BeforeAll
    fun seed() {
        database.system().use { conn ->
            gymA = insertGym(conn, "gyma")
            gymB = insertGym(conn, "gymb")
            memberA = insertUser(conn, gymA, "ana", "MEMBER", clerk = "user_ana")
            trainerB = insertUser(conn, gymB, "tomas", "TRAINER", clerk = "user_tomas")
            memberB = insertUser(conn, gymB, "bea", "MEMBER", clerk = "user_bea")
            insertUser(conn, null, "boss", "SUPERADMIN", clerk = "user_boss")
            insertProfile(conn, gymA, memberA)
            insertProfile(conn, gymB, memberB, trainerB)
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
        status: String = "ACTIVE",
    ): String = conn.prepareStatement(
        "insert into app_user (gym_id, clerk_user_id, username, display_name, role, status) " +
            "values (cast(? as uuid), ?, ?, ?, ?, ?) returning id",
    ).use { st ->
        st.setString(1, gym)
        st.setString(2, clerk)
        st.setString(3, username)
        st.setString(4, username.replaceFirstChar { it.uppercase() })
        st.setString(5, role)
        st.setString(6, status)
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

    private fun Connection.profileUsers(): List<String> = createStatement().use { st ->
        st.executeQuery("select user_id::text from member_profile order by user_id").use { rs ->
            generateSequence { if (rs.next()) rs.getString(1) else null }.toList()
        }
    }

    private fun Connection.usernames(): List<String> = createStatement().use { st ->
        st.executeQuery("select username from app_user order by username").use { rs ->
            generateSequence { if (rs.next()) rs.getString(1) else null }.toList()
        }
    }

    /** Asserts the exact failure: SQLState and, for constraints, the constraint named in the message. */
    private fun assertRejected(sqlState: String, constraint: String? = null, failure: SQLException) {
        assertEquals(sqlState, failure.sqlState, failure.message)
        constraint?.let { assertTrue(failure.message.orEmpty().contains("\"$it\""), failure.message) }
    }

    private fun rejected(sqlState: String, constraint: String, block: (Connection) -> Unit) = assertRejected(
        sqlState,
        constraint,
        assertFailsWith<SQLException> {
            database.system().use { conn ->
                conn.autoCommit = false
                try {
                    block(conn)
                } finally {
                    conn.rollback()
                }
            }
        },
    )

    private fun deniedByPolicy(gymId: String, block: (Connection) -> Unit) = assertRejected(
        ROW_LEVEL_SECURITY_VIOLATION,
        failure = assertFailsWith<SQLException> { asApp(gymId = gymId, block = block) },
    )

    @Test
    fun `a superadmin must have no gym and every other role must have one`() {
        rejected(CHECK_VIOLATION, "app_user_role_gym") { insertUser(it, gymA, "root", "SUPERADMIN") }
        rejected(CHECK_VIOLATION, "app_user_role_gym") { insertUser(it, null, "orphan", "TRAINER") }
        rejected(CHECK_VIOLATION, "app_user_role_gym") { insertUser(it, null, "orphan", "MEMBER") }
    }

    @Test
    fun `role status and username format are validated`() {
        rejected(CHECK_VIOLATION, "app_user_role_valid") { insertUser(it, gymA, "badrole", "OWNER") }
        rejected(CHECK_VIOLATION, "app_user_status_valid") { insertUser(it, gymA, "badstatus", "MEMBER", status = "BANNED") }
        rejected(CHECK_VIOLATION, "app_user_username_format") { insertUser(it, gymA, "Upper", "MEMBER") }
        rejected(CHECK_VIOLATION, "app_user_username_format") { insertUser(it, gymA, "ab", "MEMBER") }
        rejected(CHECK_VIOLATION, "app_user_username_format") { insertUser(it, gymA, "has_underscore", "MEMBER") }
        rejected(CHECK_VIOLATION, "app_user_username_format") { insertUser(it, gymA, "has.dot", "MEMBER") }
        rejected(CHECK_VIOLATION, "app_user_username_format") { insertUser(it, gymA, "-lead", "MEMBER") }
        rejected(CHECK_VIOLATION, "app_user_username_format") { insertUser(it, gymA, "trail-", "MEMBER") }
    }

    @Test
    fun `superadmin usernames are unique even though their gym is null`() {
        rejected(UNIQUE_VIOLATION, "app_user_superadmin_username_unique") { insertUser(it, null, "boss", "SUPERADMIN") }
    }

    @Test
    fun `username is unique per gym but may repeat across gyms`() {
        rejected(UNIQUE_VIOLATION, "app_user_gym_username_unique") { insertUser(it, gymA, "ana", "MEMBER") }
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
        rejected(UNIQUE_VIOLATION, "app_user_clerk_user_unique") { insertUser(it, gymB, "other", "MEMBER", clerk = "user_ana") }
    }

    @Test
    fun `a member profile cannot point at a trainer of another gym`() {
        rejected(FOREIGN_KEY_VIOLATION, "member_profile_trainer_fk") {
            val member = insertUser(it, gymA, "mia", "MEMBER")
            insertProfile(it, gymA, member, trainer = trainerB)
        }
    }

    @Test
    fun `a member profile must carry the gym of its user`() {
        rejected(FOREIGN_KEY_VIOLATION, "member_profile_user_fk") {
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
        assertEquals(listOf("bea", "tomas"), asApp(gymId = gymB) { it.usernames() })
    }

    @Test
    fun `platform roles see every user including the superadmin`() {
        assertEquals(listOf("ana", "bea", "boss", "tomas"), asApp(role = "SYSTEM") { it.usernames() })
        assertEquals(listOf("ana", "bea", "boss", "tomas"), asApp(role = "SUPERADMIN") { it.usernames() })
    }

    @Test
    fun `a gym scoped session cannot insert a user into another gym`() {
        deniedByPolicy(gymA) { insertUser(it, gymB, "intruder", "MEMBER") }
    }

    @Test
    fun `a gym scoped session cannot insert a user without a gym`() {
        deniedByPolicy(gymA) { insertUser(it, null, "ghost", "SUPERADMIN") }
    }

    @Test
    fun `gym_app sees no member profiles without a tenant and only its own with one`() {
        assertEquals(emptyList(), asApp { it.profileUsers() })
        assertEquals(listOf(memberA), asApp(gymId = gymA) { it.profileUsers() })
        assertEquals(listOf(memberB), asApp(gymId = gymB) { it.profileUsers() })
    }

    @Test
    fun `a gym scoped session cannot insert a member profile into another gym`() {
        deniedByPolicy(gymA) { insertProfile(it, gymB, UUID.randomUUID().toString()) }
    }

    private companion object {
        const val CHECK_VIOLATION = "23514"
        const val UNIQUE_VIOLATION = "23505"
        const val FOREIGN_KEY_VIOLATION = "23503"
        const val ROW_LEVEL_SECURITY_VIOLATION = "42501"
    }
}
