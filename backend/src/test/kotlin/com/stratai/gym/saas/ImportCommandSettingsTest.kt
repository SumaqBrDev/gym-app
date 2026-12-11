package com.stratai.gym.saas

import com.stratai.gym.saas.shared.CommandRefusedException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.springframework.boot.SpringApplication
import org.springframework.boot.WebApplicationType
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.MapPropertySource

class ImportCommandSettingsTest {
    @Configuration(proxyBeanMethods = false)
    class Empty

    @Test
    fun `the command turns the cleanup and the reconciler off and takes a free port, so nothing reaps or races the import`() {
        val defaults = importExerciseImagesDefaults()

        assertEquals("true", defaults["catalog.image-import.enabled"])
        assertEquals("false", defaults["media.cleanup.enabled"])
        assertEquals("false", defaults["identity.reconciler.enabled"])
        assertEquals("false", defaults["identity.registration.purge.enabled"])
        assertEquals("0", defaults["server.port"])
    }

    @Test
    fun `a booted application keeps the import settings even when the environment says the opposite`() {
        val application = SpringApplication(Empty::class.java).apply { setWebApplicationType(WebApplicationType.NONE) }
        // What a production env file or a stray `--server.port` would put in the environment.
        application.addInitializers({ context ->
            context.environment.propertySources.addFirst(
                MapPropertySource(
                    "conflicting",
                    mapOf("media.cleanup.enabled" to "true", "identity.reconciler.enabled" to "true", "server.port" to "8080", "catalog.image-import.enabled" to "false"),
                ),
            )
        })
        applyImportCommandSettings(application)

        application.run("--server.port=9090").use { context ->
            importExerciseImagesDefaults().forEach { (key, value) -> assertEquals(value, context.environment.getProperty(key), key) }
        }
    }

    @Test
    fun `a failed run prints only the exception class, because a startup failure can carry connection details`() {
        val message = importFailureMessage(IllegalStateException("jdbc:postgresql://host/db?password=secret"))

        assertEquals("Exercise image import failed: IllegalStateException", message)
        assertFalse("secret" in message)
    }

    @Test
    fun `a refusal written to be shown is printed even when startup wrapped it`() {
        val wrapped = IllegalStateException("Error creating bean", CommandRefusedException("The database has pending migrations; the import does not migrate"))

        val message = importFailureMessage(wrapped)

        assertTrue("pending migrations" in message && "does not migrate" in message, message)
    }

    @Test
    fun `the loggers that print a startup failure with its cause chain are silenced, so a URL in a cause never reaches the log`() {
        val defaults = importExerciseImagesDefaults()

        listOf(
            "logging.level.org.springframework.boot.SpringApplication",
            "logging.level.org.springframework.boot.diagnostics.LoggingFailureAnalysisReporter",
            "logging.level.org.springframework.context",
            "logging.level.org.springframework.boot.web.server.servlet.context",
            "logging.level.com.zaxxer.hikari",
        ).forEach { assertEquals("OFF", defaults[it], it) }
    }

    @Test
    fun `a refusal message is redacted before it is printed`() {
        val message = importFailureMessage(CommandRefusedException("Could not reach jdbc:postgresql://owner:s3cret@host/db"))

        assertFalse("s3cret" in message, message)
    }

    @Test
    fun `a DB_URL that embeds the credentials is refused without echoing it`() {
        val message = embeddedCredentialsMessage("jdbc:postgresql://owner:s3cret@host/db").orEmpty()

        assertTrue(message.isNotEmpty())
        assertFalse("s3cret" in message, message)
        assertTrue("DB_OWNER_USER" in message && "DB_OWNER_PASSWORD" in message, message)
        assertNull(embeddedCredentialsMessage("jdbc:postgresql://host:5432/db?sslmode=require"))
        assertNull(embeddedCredentialsMessage(null))
    }

    @Test
    fun `every place the database URL can come from is checked`() {
        val bad = "jdbc:postgresql://u:s3cret@host/db"
        val ok = "jdbc:postgresql://host/db"

        assertTrue(configuredDatabaseUrls(emptyArray(), mapOf("SPRING_DATASOURCE_URL" to bad), emptyMap()).any { it == bad })
        assertTrue(configuredDatabaseUrls(emptyArray(), mapOf("SPRING_FLYWAY_URL" to bad), emptyMap()).any { it == bad })
        assertTrue(configuredDatabaseUrls(arrayOf("--spring.datasource.url=$bad"), emptyMap(), emptyMap()).any { it == bad })
        assertTrue(configuredDatabaseUrls(arrayOf("--spring.flyway.url=$bad"), emptyMap(), emptyMap()).any { it == bad })
        assertTrue(configuredDatabaseUrls(emptyArray(), emptyMap(), mapOf("DB_URL" to bad)).any { it == bad })
        assertTrue(configuredDatabaseUrls(emptyArray(), emptyMap(), mapOf("spring.datasource.url" to bad)).any { it == bad })
        assertNotNull(embeddedCredentialsMessage(listOf(ok, bad)))
        assertNull(embeddedCredentialsMessage(listOf(ok, null)))
    }

    @Test
    fun `asking for both one-off commands at once is refused`() {
        assertNotNull(conflictingCommandsMessage(arrayOf("--bootstrap-superadmin", "--import-exercise-images", "--dir=/x")))
        assertNull(conflictingCommandsMessage(arrayOf("--import-exercise-images", "--dir=/x")))
        assertNull(conflictingCommandsMessage(arrayOf("--bootstrap-superadmin")))
        assertNull(conflictingCommandsMessage(emptyArray()))
    }
}
