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
    fun `asking for both one-off commands at once is refused`() {
        assertNotNull(conflictingCommandsMessage(arrayOf("--bootstrap-superadmin", "--import-exercise-images", "--dir=/x")))
        assertNull(conflictingCommandsMessage(arrayOf("--import-exercise-images", "--dir=/x")))
        assertNull(conflictingCommandsMessage(arrayOf("--bootstrap-superadmin")))
        assertNull(conflictingCommandsMessage(emptyArray()))
    }
}
