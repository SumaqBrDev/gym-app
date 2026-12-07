package com.stratai.gym.saas.media.application

import com.stratai.gym.saas.media.api.MediaReferenceChecker
import com.stratai.gym.saas.media.domain.MediaObject
import com.stratai.gym.saas.media.domain.MediaStatus
import com.stratai.gym.saas.shared.CoordinatorUseCase
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate

/** What one cleanup run did. [skipped] media were claimed or completed while the run looked at them. */
data class MediaCleanupReport(
    val deleted: Int = 0,
    val skipped: Int = 0,
    val failed: Int = 0,
    /** The storage did not answer, so the rest of the batch was left for the next run. */
    val stoppedEarly: Boolean = false,
)

/**
 * Deletes media nobody will use (design D12): uploads that never completed, [pendingGrace] after their signed URL
 * expired, and completed media no module references, [unreferencedGrace] after they were completed or announced. What
 * references a media is asked to every [MediaReferenceChecker], so this module knows no owner. Replacing a logo, replacing
 * an exercise's media or deleting a custom exercise therefore needs no delete of its own: the old media is simply reaped.
 *
 * Each media is deleted in its own short transaction as `SYSTEM`: the row goes first and only if it is still PENDING or
 * READY and still old enough, and a foreign key from an owner makes the delete fail when the media was claimed after the
 * claims were read, so neither a completion nor a new reference can race the delete. The object is removed inside that
 * transaction, so when the storage fails the row stays and the next run retries; an object that is already gone is fine.
 * A run deletes at most [batchSize] media per kind and a storage outage ends it. Only ids are logged.
 */
@Service
@CoordinatorUseCase
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class CleanUpMediaUseCase(
    private val media: MediaRepository,
    private val storage: ObjectStorage,
    private val references: List<MediaReferenceChecker>,
    private val tx: TransactionTemplate,
    private val clock: Clock,
    @Value("\${media.cleanup.batch-size:100}") private val batchSize: Int,
    @Value("\${media.cleanup.pending-grace:PT1H}") private val pendingGrace: Duration,
    @Value("\${media.cleanup.unreferenced-grace:PT24H}") private val unreferencedGrace: Duration,
) {
    fun cleanUp(): MediaCleanupReport {
        val now = clock.instant()
        var report = MediaCleanupReport()
        report = sweep(report, MediaStatus.PENDING, now.minus(pendingGrace), claimed = { emptySet() })
        if (report.stoppedEarly) return report
        return sweep(report, MediaStatus.READY, now.minus(unreferencedGrace), claimed = ::claimedAmong)
    }

    /**
     * Pages through the stale media of one [status] oldest first, deleting the ones that are not [claimed] until
     * [batchSize] were deleted. The page moves on with a keyset, so media that are claimed and stay never hide the ones behind them.
     */
    private fun sweep(start: MediaCleanupReport, status: MediaStatus, cutoff: Instant, claimed: (Set<UUID>) -> Set<UUID>): MediaCleanupReport {
        var report = start
        var deletedHere = 0
        var after: MediaObject? = null
        while (deletedHere < batchSize) {
            val page = asSystem { media.findStale(status, cutoff, after, batchSize) }.orEmpty()
            if (page.isEmpty()) break
            val stillClaimed = claimed(page.map { it.id }.toSet())
            for (candidate in page.filter { it.id !in stillClaimed }) {
                if (deletedHere >= batchSize) break
                val outcome = try {
                    delete(candidate, status, cutoff)
                } catch (e: ObjectStorageUnavailableException) {
                    logger.warn("Media cleanup stopped, storage unavailable (media {})", candidate.id)
                    return report.copy(stoppedEarly = true)
                } catch (e: RuntimeException) {
                    logger.warn("Could not clean up media {}: {}", candidate.id, e.javaClass.simpleName)
                    report = report.copy(failed = report.failed + 1)
                    continue
                }
                if (outcome) deletedHere++
                report = if (outcome) report.copy(deleted = report.deleted + 1) else report.copy(skipped = report.skipped + 1)
            }
            after = page.last()
        }
        return report
    }

    /** True when the media is gone; false when it was claimed or completed meanwhile and so must stay. */
    private fun delete(candidate: MediaObject, status: MediaStatus, cutoff: Instant): Boolean = try {
        asSystem {
            if (!media.deleteIfStale(candidate.id, status, cutoff)) {
                false
            } else {
                storage.delete(candidate.storageKey)
                true
            }
        } == true
    } catch (_: DataIntegrityViolationException) {
        false
    }

    private fun claimedAmong(ids: Set<UUID>): Set<UUID> = asSystem { references.flatMapTo(HashSet()) { it.referenced(ids) } }.orEmpty()

    /** Binds SYSTEM before the transaction starts: the transaction manager reads the context when it begins. */
    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(SYSTEM_CONTEXT) { tx.execute { block() } }

    private companion object {
        val logger = LoggerFactory.getLogger(CleanUpMediaUseCase::class.java)
        val SYSTEM_CONTEXT = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)
    }
}
