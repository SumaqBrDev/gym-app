package com.stratai.gym.saas.catalog.application

import com.stratai.gym.saas.media.api.MediaImportException
import java.io.IOException
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.jdbc.BadSqlGrammarException

/** The reason printed next to a FAILED exercise: enough to diagnose, never a credential, a URL or a key. */
class ImportFailureReasonTest {
    @Test
    fun `a media failure names its safe storage detail`() {
        val error = MediaImportException("The storage is unavailable", RuntimeException("boom"), "InvalidArgument, status 400")

        assertEquals("MediaImportException: The storage is unavailable (InvalidArgument, status 400)", ImportFailureReason.of(error))
    }

    @Test
    fun `a media failure without a detail prints its own message`() {
        assertEquals("MediaImportException: The file is empty", ImportFailureReason.of(MediaImportException("The file is empty")))
    }

    @Test
    fun `a media message that carries credentials is redacted`() {
        val reason = ImportFailureReason.of(MediaImportException("failed for jdbc:postgresql://user:pass@host/db"))

        assertFalse("pass" in reason, reason)
    }

    @Test
    fun `a data access failure prints the SQLState of its root cause and nothing else`() {
        val root = SQLException("password authentication failed for user admin password=hunter2", "28P01")
        val error = DataAccessResourceFailureException("could not connect to jdbc:postgresql://admin:hunter2@host/db", root)

        assertEquals("DataAccessResourceFailureException (SQLState 28P01)", ImportFailureReason.of(error))
    }

    @Test
    fun `a data access failure without a SQLState prints the root cause class`() {
        val error = BadSqlGrammarException("task", "select 1", SQLException("syntax", null as String?))

        assertEquals("BadSqlGrammarException", ImportFailureReason.of(error))
    }

    @Test
    fun `an IO failure prints the class of its root cause and never its message`() {
        val error = IOException("cannot read /secret/path", IllegalStateException("token=abc"))

        assertEquals("IOException: IllegalStateException", ImportFailureReason.of(error))
    }

    @Test
    fun `an exercise failure prints its own domain message`() {
        assertEquals("ExerciseException: an image is no longer available", ImportFailureReason.of(ExerciseException.Invalid("an image is no longer available")))
    }

    @Test
    fun `control characters and newlines are stripped from every printed piece`() {
        val error = MediaImportException("bad\nline\u001B[31m\u0007", null, "Code\r\nInjected: FAILED x")

        val reason = ImportFailureReason.of(error)

        assertFalse(reason.any { it.isISOControl() }, reason)
    }

    @Test
    fun `the reason is capped at 200 characters`() {
        val reason = ImportFailureReason.of(ExerciseException.Invalid("x".repeat(1000)))

        assertEquals(200, reason.length)
    }

    @Test
    fun `a signed URL in a message is masked with the mask present`() {
        val reason = ImportFailureReason.of(MediaImportException("failed https://h/k?X-Amz-Signature=deadbeef&AWSAccessKeyId=AKIAIOSFODNN7EXAMPLE"))

        assertFalse("deadbeef" in reason || "IOSFODNN7EXAMPLE" in reason, reason)
        assertTrue("***" in reason, reason)
    }

    @Test
    fun `the SQLState is found on a chained next exception`() {
        val head = SQLException("outer", null as String?)
        head.nextException = SQLException("inner", "08006")

        assertEquals("DataAccessResourceFailureException (SQLState 08006)", ImportFailureReason.of(DataAccessResourceFailureException("x", head)))
    }

    @Test
    fun `any other runtime failure prints its class name only`() {
        assertEquals("IllegalStateException", ImportFailureReason.of(IllegalStateException("token=abc https://u:p@h")))
    }
}
