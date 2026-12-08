package com.stratai.gym.saas.catalog.adapter.`in`.cli

import java.net.UnknownHostException
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.flywaydb.core.api.FlywayException

/** What the guard tells the operator for each kind of Flyway failure; none of the messages carries exception text. */
class ImportFailureClassificationTest {
    private fun message(e: FlywayException) = refusalFor(e).message.orEmpty()

    @Test
    fun `a rejected login is a connection failure that names the SQLState`() {
        val message = message(FlywayException("boom owner:s3cret@host", SQLException("password authentication failed for user owner", "28P01")))

        assertTrue("Could not connect to the database" in message, message)
        assertTrue("28P01" in message, message)
        assertTrue("SQLException" in message, message)
        assertFalse("s3cret" in message || "owner" in message.replace("DB_OWNER", ""), message)
    }

    @Test
    fun `a connection exception class 08 is a connection failure`() {
        assertTrue("08001" in message(FlywayException("x", SQLException("The connection attempt failed.", "08001", UnknownHostException("u:p@host")))))
    }

    @Test
    fun `an unknown host without an SQLState is a connection failure that names the root class`() {
        val message = message(FlywayException("x", UnknownHostException("u:s3cret@host")))

        assertTrue("Could not connect to the database" in message, message)
        assertTrue("UnknownHostException" in message, message)
        assertFalse("s3cret" in message, message)
    }

    @Test
    fun `a Flyway failure that is not about the connection is not called one`() {
        val message = message(FlywayException("Unable to parse statement with s3cret", SQLException("syntax error", "42601")))

        assertTrue("Flyway validation failed: FlywayException" in message, message)
        assertFalse("Could not connect" in message, message)
        assertFalse("s3cret" in message, message)
    }
}
