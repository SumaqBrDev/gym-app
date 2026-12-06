package com.stratai.gym.saas

import com.stratai.gym.saas.identity.application.BootstrapCleanupException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BootstrapFailureMessageTest {
    @Test
    fun `a leftover Clerk user failure prints its guidance even when the runner wrapped it`() {
        val wrapped = IllegalStateException("Failed to execute ApplicationRunner", BootstrapCleanupException("Clerk user left; rerun the command"))

        val message = bootstrapFailureMessage(wrapped)

        assertTrue("BootstrapCleanupException" in message && "rerun the command" in message, message)
    }

    @Test
    fun `any other failure prints only the exception class`() {
        val message = bootstrapFailureMessage(IllegalStateException("jdbc:postgresql://host/db?password=secret"))

        assertEquals("Superadmin bootstrap failed: IllegalStateException", message)
        assertFalse("secret" in message)
    }
}
