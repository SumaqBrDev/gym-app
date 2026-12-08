package com.stratai.gym.saas.media.application

import com.stratai.gym.saas.media.api.MediaImportException
import com.stratai.gym.saas.media.api.MediaPurpose
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.time.Clock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.SimpleTransactionStatus
import org.springframework.transaction.support.TransactionTemplate

/** A storage failure reaches the operator with its cause and its safe detail instead of being swallowed. */
class MediaImporterFailureDetailTest {
    private val unavailable = ObjectStorageUnavailableException(RuntimeException("sdk"), "InvalidArgument, status 400")

    private val transactions = mock(PlatformTransactionManager::class.java).also { `when`(it.getTransaction(org.mockito.ArgumentMatchers.any())).thenReturn(SimpleTransactionStatus()) }

    private val failingStorage = object : ObjectStorage {
        override fun presignUpload(key: String, contentType: String, sizeBytes: Long): PresignedUpload = throw UnsupportedOperationException()

        override fun presignDownload(key: String): String = throw UnsupportedOperationException()

        override fun head(key: String): StoredObject? = throw unavailable

        override fun put(key: String, contentType: String, bytes: ByteArray): String? = throw unavailable

        override fun delete(key: String) = throw unavailable
    }

    @Test
    fun `an unavailable storage is wrapped keeping the cause and the safe detail`() {
        val importer = MediaImporterService(mock(MediaRepository::class.java), failingStorage, TransactionTemplate(transactions), Clock.systemUTC())

        val error = assertFailsWith<MediaImportException> {
            TenantContextHolder.with(TenantContext(gymId = null, userId = null, role = Role.SUPERADMIN)) {
                importer.importGlobal(MediaPurpose.EXERCISE_MEDIA, "image/png", ByteArray(16) { 1 })
            }
        }

        assertEquals("The storage is unavailable", error.message)
        assertEquals("InvalidArgument, status 400", error.detail)
        assertSame(unavailable, error.cause)
    }
}
