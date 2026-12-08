package com.stratai.gym.saas.catalog.application

import com.stratai.gym.saas.media.api.MediaImportException
import java.io.IOException
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
}
