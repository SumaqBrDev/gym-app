package com.stratai.gym.saas.catalog.application

import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.media.S3TestConfiguration
import com.stratai.gym.saas.media.S3TestStorage
import com.stratai.gym.saas.media.adapter.out.s3.S3ObjectStorage
import com.stratai.gym.saas.media.application.ObjectStorage
import com.stratai.gym.saas.media.application.ObjectStorageUnavailableException
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate

/** The storage fails in the middle of an import: the failed exercise keeps no gallery, the others are kept, and the next run finishes the job. */
@Import(TestcontainersConfiguration::class, S3TestConfiguration::class, ExerciseImageImportRecoveryTest.FlakyStorageConfig::class)
@SpringBootTest
class ExerciseImageImportRecoveryTest @Autowired constructor(
    private val service: ExerciseImageImportService,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    @TempDir
    lateinit var dir: Path

    /** Stores through the real SeaweedFS but refuses the put numbered [failAt] (1-based) while it is set. */
    class FlakyStorage(private val real: ObjectStorage) : ObjectStorage by real {
        val puts = AtomicInteger()

        @Volatile
        var failAt: Int? = null

        @Volatile
        var failure: () -> RuntimeException = { ObjectStorageUnavailableException(RuntimeException("down")) }

        override fun put(key: String, contentType: String, bytes: ByteArray): String? {
            if (puts.incrementAndGet() == failAt) throw failure()
            return real.put(key, contentType, bytes)
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    class FlakyStorageConfig {
        @Bean
        @Primary
        fun flakyStorage(): FlakyStorage = FlakyStorage(S3ObjectStorage(S3TestStorage.properties()))
    }

    @Autowired
    lateinit var flaky: FlakyStorage

    private val superadmin = TenantContext(gymId = null, userId = null, role = Role.SUPERADMIN)
    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    private fun seed(): Pair<UUID, String> {
        val id = UUID.randomUUID()
        val en = "Recovery " + UUID.randomUUID().toString().replace("-", "").take(10)
        asSystem {
            jdbc.update("insert into exercise (id, muscle_group, equipment) values (?, 'calves', 'other')", id)
            listOf("es", "en", "pt-BR").forEach { jdbc.update("insert into exercise_translation (exercise_id, locale, name, description) values (?, ?, ?, 'd')", id, it, if (it == "en") en else "$en $it") }
        }
        return id to en
    }

    private fun png(name: String, shade: Int) {
        val image = BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB).apply { for (x in 0 until 8) for (y in 0 until 8) setRGB(x, y, shade * 0x010101 + x) }
        ImageIO.write(image, "png", dir.resolve(name).toFile())
    }

    private fun gallery(exerciseId: UUID): List<UUID> = checkNotNull(
        asSystem { jdbc.queryForList("select media_id from exercise_image where exercise_id = ? order by position", UUID::class.java, exerciseId).filterNotNull() },
    )

    private fun pendingMedia(): Long = checkNotNull(asSystem { jdbc.queryForObject("select count(*) from media_object where status = 'PENDING'", Long::class.java) })

    private fun run() = TenantContextHolder.with(superadmin) { service.run(dir, dryRun = false, replace = false) }

    @Test
    fun `a failure on one exercise leaves it without a gallery, keeps the others and a rerun completes the import`() {
        val (a, aEn) = seed()
        val (b, bEn) = seed()
        png("a1.png", 10)
        png("a2.png", 20)
        png("b1.png", 30)
        png("b2.png", 40)
        Files.writeString(
            dir.resolve("manifest.json"),
            """{"exercises":[{"en":"$aEn","images":["a1.png","a2.png"]},{"en":"$bEn","images":["b1.png","b2.png"]}]}""",
        )
        val pendingBefore = pendingMedia()
        flaky.puts.set(0)
        flaky.failAt = 4 // the second image of the second exercise

        val first = run()

        assertFalse(first.succeeded)
        assertEquals(listOf(ImportOutcome.IMPORTED, ImportOutcome.FAILED), first.results.map { it.outcome })
        assertEquals("MediaImportException: The storage is unavailable", first.results[1].reason)
        assertEquals(2, gallery(a).size)
        assertEquals(emptyList(), gallery(b), "a half-uploaded exercise gets no gallery")
        assertEquals(pendingBefore + 1, pendingMedia(), "the image whose upload failed stays PENDING for the cleanup to reap")

        flaky.failAt = null
        val second = run()

        assertTrue(second.succeeded, second.problems.toString())
        assertEquals(listOf(ImportOutcome.SKIPPED, ImportOutcome.IMPORTED), second.results.map { it.outcome })
        assertEquals(2, gallery(b).size)
    }

    @Test
    fun `an unexpected runtime failure on one exercise is reported by class name and does not abort the run`() {
        val (a, aEn) = seed()
        val (b, bEn) = seed()
        png("u1.png", 50)
        png("u2.png", 60)
        Files.writeString(dir.resolve("manifest.json"), """{"exercises":[{"en":"$aEn","images":["u1.png"]},{"en":"$bEn","images":["u2.png"]}]}""")
        flaky.puts.set(0)
        flaky.failAt = 1
        flaky.failure = { IllegalStateException("secret https://user:pw@host") }

        val report = try {
            run()
        } finally {
            flaky.failAt = null
            flaky.failure = { ObjectStorageUnavailableException(RuntimeException("down")) }
        }

        assertEquals(listOf(ImportOutcome.FAILED, ImportOutcome.IMPORTED), report.results.map { it.outcome })
        assertEquals("IllegalStateException", report.results[0].reason)
        assertEquals(emptyList(), gallery(a))
        assertEquals(1, gallery(b).size)
    }
}
