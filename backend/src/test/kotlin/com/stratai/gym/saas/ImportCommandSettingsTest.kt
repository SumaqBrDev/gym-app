package com.stratai.gym.saas

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class ImportCommandSettingsTest {
    @Test
    fun `the command turns the cleanup and the reconciler off and takes a free port, so nothing reaps or races the import`() {
        val defaults = importExerciseImagesDefaults()

        assertEquals("true", defaults["catalog.image-import.enabled"])
        assertEquals("false", defaults["media.cleanup.enabled"])
        assertEquals("false", defaults["identity.reconciler.enabled"])
        assertEquals("0", defaults["server.port"])
    }

    @Test
    fun `a failed run prints only the exception class, because a startup failure can carry connection details`() {
        val message = importFailureMessage(IllegalStateException("jdbc:postgresql://host/db?password=secret"))

        assertEquals("Exercise image import failed: IllegalStateException", message)
        assertFalse("secret" in message)
    }
}
