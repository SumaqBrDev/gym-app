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

    @Test
    fun `special characters in a password never leave a tail after redaction and are all detected`() {
        listOf("p@ss", "pa/ss", "pa?ss", "pa:ss", "p%40ss", "pa#ss", "a@b@c").forEach { password ->
            val url = "jdbc:postgresql://u:$password@db.example.com/gym"

            assertTrue(ConnectionDetailsRedactor.hasEmbeddedCredentials(url), url)
            val redacted = ConnectionDetailsRedactor.redact("UnknownHostException: $url")
            val secretPart = password.replace("%40", "@").split('@', '/', '?', ':', '#').filter { it.length > 1 }
            secretPart.forEach { assertFalse(it in redacted, "$it leaked: $redacted") }
            assertTrue("db.example.com" in redacted, redacted)
        }
    }

    @Test
    fun `a bare host string with an at sign in the password is redacted to the last at sign`() {
        val redacted = ConnectionDetailsRedactor.redact("java.net.UnknownHostException: u:p@ss@db.example.com")

        assertFalse("ss@" in redacted || "p@" in redacted, redacted)
        assertTrue("db.example.com" in redacted, redacted)
    }

    @Test
    fun `signed URL parameters are masked`() {
        val text = ConnectionDetailsRedactor.redact(
            "PUT https://b.example.com/k?X-Amz-Credential=AKIAABCDEFGHIJKLMNOP%2F2026&X-Amz-Signature=deadbeef&AWSAccessKeyId=AKIA1234&Signature=abc%3D&X-Amz-Date=1",
        )

        listOf("deadbeef", "AKIAABCDEFGHIJKLMNOP", "AKIA1234", "abc%3D").forEach { assertFalse(it in text, text) }
        assertTrue("X-Amz-Signature=***" in text && "X-Amz-Credential=***" in text && "AWSAccessKeyId=***" in text && "Signature=***" in text, text)
        assertTrue("X-Amz-Date=1" in text, text)
    }

    @Test
    fun `an AWS access key id on its own is masked`() {
        val text = ConnectionDetailsRedactor.redact("The key AKIAIOSFODNN7EXAMPLE and ASIAIOSFODNN7EXAMPLE are invalid")

        assertFalse("IOSFODNN7EXAMPLE" in text, text)
        assertEquals("The key *** and *** are invalid", text)
    }

    @Test
    fun `an existing mask is present for userinfo`() {
        assertTrue("***@" in ConnectionDetailsRedactor.redact("jdbc:postgresql://u:p@h/db"))
    }
}
