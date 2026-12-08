package com.stratai.gym.saas.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConnectionDetailsRedactorTest {
    @Test
    fun `userinfo in a URL is redacted`() {
        val text = ConnectionDetailsRedactor.redact("Cannot open jdbc:postgresql://gym_owner:s3cret@db.example.com/gym?sslmode=require")

        assertFalse("s3cret" in text, text)
        assertFalse("gym_owner" in text, text)
        assertTrue("db.example.com" in text, text)
    }

    @Test
    fun `bare user and password before a host are redacted, as pgjdbc reports an unknown host`() {
        val text = ConnectionDetailsRedactor.redact("java.net.UnknownHostException: gym_owner:s3cret@db.example.com")

        assertFalse("s3cret" in text, text)
        assertTrue("db.example.com" in text, text)
    }

    @Test
    fun `password and user query parameters are redacted`() {
        val text = ConnectionDetailsRedactor.redact("jdbc:postgresql://host/db?user=owner&password=s3cret&sslmode=require")

        assertFalse("s3cret" in text, text)
        assertFalse("owner" in text, text)
        assertTrue("sslmode=require" in text, text)
    }

    @Test
    fun `text without credentials is left alone`() {
        val plain = "Connection refused: host/10.0.0.1:5432 at 12:30:45"

        assertEquals(plain, ConnectionDetailsRedactor.redact(plain))
    }

    @Test
    fun `a JDBC URL with embedded userinfo is detected, one without is not`() {
        assertTrue(ConnectionDetailsRedactor.hasEmbeddedCredentials("jdbc:postgresql://user:pass@host/db"))
        assertTrue(ConnectionDetailsRedactor.hasEmbeddedCredentials("jdbc:postgresql://user@host/db"))
        assertTrue(ConnectionDetailsRedactor.hasEmbeddedCredentials("jdbc:postgresql://host/db?password=x"))
        assertFalse(ConnectionDetailsRedactor.hasEmbeddedCredentials("jdbc:postgresql://host:5432/db?sslmode=require"))
        assertFalse(ConnectionDetailsRedactor.hasEmbeddedCredentials(null))
    }
}
