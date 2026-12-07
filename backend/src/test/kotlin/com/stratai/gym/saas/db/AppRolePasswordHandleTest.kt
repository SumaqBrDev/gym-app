package com.stratai.gym.saas.db

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.stratai.gym.saas.shared.AppPasswordFormat
import com.stratai.gym.saas.shared.AppRolePasswordCallback
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DatabaseMetaData
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.Statement
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.flywaydb.core.api.callback.Context
import org.flywaydb.core.api.callback.Event
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory

/**
 * `handle` against a fake Flyway context whose connection fails like a refusing server would, with the secret echoed
 * in the driver message. The container tests cannot reach this path: Flyway fails to authenticate before the callback.
 */
class AppRolePasswordHandleTest {

    private companion object {
        const val CANARY = "canary-secret-4711"
    }

    private lateinit var logger: Logger
    private lateinit var appender: ListAppender<ILoggingEvent>
    private val executed = mutableListOf<String>()

    @BeforeEach
    fun captureLogs() {
        logger = LoggerFactory.getLogger(AppRolePasswordCallback::class.java) as Logger
        appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
    }

    @AfterEach
    fun releaseLogs() {
        logger.detachAppender(appender)
    }

    /** A context whose connection reports [tls] for the session and throws [executeFailure] on the ALTER ROLE. */
    private fun context(tls: Boolean, executeFailure: SQLException?, url: String = "jdbc:postgresql://db.example.com/gym"): Context {
        val resultSet = proxy<ResultSet> { name, args ->
            when (name) {
                "next" -> true
                "getBoolean" -> tls
                "getString" -> "alter role \"gym_app\" password '$CANARY'"
                "close" -> null
                else -> error("unexpected ResultSet.$name")
            }
        }
        val statement = proxy<Statement> { name, args ->
            when (name) {
                "executeQuery" -> resultSet
                "execute" -> {
                    executed += args!![0] as String
                    executeFailure?.let { throw it }
                    true
                }
                "close" -> null
                else -> error("unexpected Statement.$name")
            }
        }
        val prepared = proxy<PreparedStatement> { name, _ ->
            when (name) {
                "setString" -> null
                "executeQuery" -> resultSet
                "close" -> null
                else -> error("unexpected PreparedStatement.$name")
            }
        }
        val metaData = proxy<DatabaseMetaData> { name, _ ->
            when (name) {
                "getURL" -> url
                else -> error("unexpected DatabaseMetaData.$name")
            }
        }
        val connection = proxy<Connection> { name, _ ->
            when (name) {
                "getMetaData" -> metaData
                "createStatement" -> statement
                "prepareStatement" -> prepared
                else -> error("unexpected Connection.$name")
            }
        }
        return proxy<Context> { name, _ -> if (name == "getConnection") connection else error("unexpected Context.$name") }
    }

    private inline fun <reified T> proxy(crossinline answer: (String, Array<Any?>?) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
            try {
                answer(method.name, args)
            } catch (e: InvocationTargetException) {
                throw e.targetException
            }
        } as T

    private fun callback(format: AppPasswordFormat) = AppRolePasswordCallback("gym_app", CANARY, format)

    private fun allMessages(failure: Throwable) =
        generateSequence(failure) { it.cause }.map { it.message.orEmpty() }.toList()

    @Test
    fun `a refused ALTER ROLE fails with the SQL state only and never echoes the driver message`() {
        val driver = SQLException("ERROR: alter role \"gym_app\" password '$CANARY'", "XX000")

        val failure = assertFailsWith<IllegalStateException> {
            callback(AppPasswordFormat.SCRAM_VERIFIER).handle(Event.AFTER_MIGRATE, context(tls = false, executeFailure = driver))
        }

        assertEquals("Could not provision the application role password (SQL state XX000)", failure.message)
        assertNull(failure.cause)
        assertTrue(appender.list.none { it.formattedMessage.contains(CANARY) || it.throwableProxy != null })
    }

    @Test
    fun `plaintext mode keeps the same failure contract`() {
        val driver = SQLException("ERROR: alter role \"gym_app\" password '$CANARY'", "XX000")

        val failure = assertFailsWith<IllegalStateException> {
            callback(AppPasswordFormat.PLAINTEXT).handle(Event.AFTER_MIGRATE, context(tls = true, executeFailure = driver))
        }

        assertEquals("Could not provision the application role password (SQL state XX000)", failure.message)
        assertNull(failure.cause)
        assertTrue(allMessages(failure).none { it.contains(CANARY) })
        assertTrue(appender.list.none { it.formattedMessage.contains(CANARY) || it.throwableProxy != null })
    }

    @Test
    fun `an insufficient privilege leaves the role alone with a warning that does not carry the secret`() {
        val driver = SQLException("permission denied: password '$CANARY'", "42501")

        callback(AppPasswordFormat.SCRAM_VERIFIER).handle(Event.AFTER_MIGRATE, context(tls = false, executeFailure = driver))

        val warnings = appender.list.filter { it.level == Level.WARN }
        assertEquals(1, warnings.size)
        assertTrue(warnings.single().formattedMessage.contains("gym_app"))
        assertTrue(appender.list.none { it.formattedMessage.contains(CANARY) || it.throwableProxy != null })
    }

    @Test
    fun `plaintext mode refuses a session without TLS before sending anything`() {
        val failure = assertFailsWith<IllegalStateException> {
            callback(AppPasswordFormat.PLAINTEXT).handle(Event.AFTER_MIGRATE, context(tls = false, executeFailure = null))
        }

        assertTrue(failure.message.orEmpty().contains("TLS"))
        assertTrue(failure.message.orEmpty().contains("sslmode"))
        assertTrue(allMessages(failure).none { it.contains(CANARY) })
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `a successful run logs without the secret`() {
        callback(AppPasswordFormat.PLAINTEXT).handle(Event.AFTER_MIGRATE, context(tls = true, executeFailure = null))

        assertEquals(1, executed.size)
        assertTrue(appender.list.isNotEmpty())
        assertTrue(appender.list.none { it.formattedMessage.contains(CANARY) })
    }

    private fun plaintextRun(url: String, serverTls: Boolean) =
        callback(AppPasswordFormat.PLAINTEXT).handle(Event.AFTER_MIGRATE, context(tls = serverTls, executeFailure = null, url = url))

    @Test
    fun `a client enforced TLS mode is accepted even when the server session reports no TLS, as behind Neon`() {
        for (mode in listOf("require", "verify-ca", "verify-full")) {
            executed.clear()
            plaintextRun("jdbc:postgresql://ep-x.neon.tech/gym?user=a&sslmode=$mode", serverTls = false)
            assertEquals(1, executed.size)
        }
    }

    @Test
    fun `ssl true without a weaker sslmode counts as enforced TLS`() {
        plaintextRun("jdbc:postgresql://h/gym?ssl=true", serverTls = false)
        assertEquals(1, executed.size)

        assertFailsWith<IllegalStateException> { plaintextRun("jdbc:postgresql://h/gym?ssl=true&sslmode=prefer", serverTls = false) }
    }

    @Test
    fun `a missing or non enforcing sslmode is refused when the server reports no TLS either`() {
        for (url in listOf("jdbc:postgresql://h/gym", "jdbc:postgresql://h/gym?sslmode=prefer", "jdbc:postgresql://h/gym?sslmode=allow", "jdbc:postgresql://h/gym?sslmode=disable")) {
            val failure = assertFailsWith<IllegalStateException> { plaintextRun(url, serverTls = false) }
            assertTrue(failure.message.orEmpty().contains("TLS"))
            assertTrue(allMessages(failure).none { it.contains(CANARY) })
        }
        assertTrue(executed.isEmpty())
    }

    @Test
    fun `a server reporting TLS is still an accepted path`() {
        plaintextRun("jdbc:postgresql://h/gym?sslmode=prefer", serverTls = true)
        assertEquals(1, executed.size)
    }
}
