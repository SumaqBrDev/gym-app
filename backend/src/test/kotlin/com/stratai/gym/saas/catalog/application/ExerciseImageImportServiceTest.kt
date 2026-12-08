package com.stratai.gym.saas.catalog.application

import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.media.S3TestConfiguration
import com.stratai.gym.saas.media.S3TestStorage
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate

/**
 * The image import end to end over the real database and storage, with fixture PNGs written to a temporary directory:
 * a dry run writes nothing, a rerun is a no-op, `--replace` swaps the gallery, and a bad manifest is refused whole.
 */
@Import(TestcontainersConfiguration::class, S3TestConfiguration::class)
@SpringBootTest
class ExerciseImageImportServiceTest @Autowired constructor(
    private val service: ExerciseImageImportService,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    @TempDir
    lateinit var dir: Path

    private val superadmin = TenantContext(gymId = null, userId = null, role = Role.SUPERADMIN)
    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    private fun run(dryRun: Boolean = false, replace: Boolean = false) = TenantContextHolder.with(superadmin) { service.run(dir, dryRun, replace) }

    private fun unique() = "Fixture " + UUID.randomUUID().toString().replace("-", "").take(10)

    private fun seed(en: String = unique(), archived: Boolean = false): Pair<UUID, String> {
        val id = UUID.randomUUID()
        asSystem {
            jdbc.update("insert into exercise (id, muscle_group, equipment, archived_at) values (?, 'calves', 'other', case when ? then now() end)", id, archived)
            listOf("es", "en", "pt-BR").forEach { locale ->
                jdbc.update("insert into exercise_translation (exercise_id, locale, name, description) values (?, ?, ?, 'd')", id, locale, if (locale == "en") en else "$en $locale")
            }
        }
        return id to en
    }

    /** A real, small PNG whose pixels depend on [shade], so two fixtures never have the same bytes. */
    private fun png(name: String, shade: Int) {
        val image = BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB).apply { for (x in 0 until 8) for (y in 0 until 8) setRGB(x, y, shade * 0x010101 + x) }
        ImageIO.write(image, "png", dir.resolve(name).toFile())
    }

    private fun manifest(vararg entries: Pair<String, List<String>>) {
        val body = entries.joinToString(",") { (en, files) -> """{"en":"$en","images":[${files.joinToString(",") { "\"$it\"" }}]}""" }
        Files.writeString(dir.resolve("manifest.json"), """{"exercises":[$body]}""")
    }

    private fun gallery(exerciseId: UUID): List<UUID> = checkNotNull(
        asSystem { jdbc.queryForList("select media_id from exercise_image where exercise_id = ? order by position", UUID::class.java, exerciseId).filterNotNull() },
    )

    private fun mediaCount(): Long = checkNotNull(asSystem { jdbc.queryForObject("select count(*) from media_object", Long::class.java) })

    private fun outcomes(report: ImportReport) = report.results.map { it.outcome }

    @Test
    fun `an import stores each file as a READY global image and makes them the gallery in manifest order`() {
        val (id, en) = seed()
        png("a.png", 10)
        png("b.png", 90)
        png("c.png", 200)
        manifest(en to listOf("c.png", "a.png", "b.png"))

        val report = run()

        assertTrue(report.succeeded, report.problems.toString())
        assertEquals(listOf(ImportOutcome.IMPORTED), outcomes(report))
        val media = gallery(id)
        assertEquals(3, media.size)
        val rows = checkNotNull(asSystem { media.map { jdbc.queryForMap("select * from media_object where id = ?", it) } })
        assertTrue(rows.all { it["status"] == "READY" && it["gym_id"] == null && it["purpose"] == "EXERCISE_MEDIA" && it["content_type"] == "image/png" })
        S3TestStorage.client().use { s3 ->
            val first = s3.getObject({ it.bucket(S3TestStorage.BUCKET).key(rows[0]["storage_key"] as String) }, software.amazon.awssdk.core.sync.ResponseTransformer.toBytes())
            assertTrue(Files.readAllBytes(dir.resolve("c.png")).contentEquals(first.asByteArray()), "position 1 is the first file of the manifest")
        }
    }

    @Test
    fun `a dry run reports what would be imported and writes nothing`() {
        val (id, en) = seed()
        png("a.png", 10)
        manifest(en to listOf("a.png"))
        val before = mediaCount()

        val report = run(dryRun = true)

        assertEquals(listOf(ImportOutcome.WOULD_IMPORT), outcomes(report))
        assertEquals(before, mediaCount())
        assertEquals(emptyList(), gallery(id))
    }

    @Test
    fun `a rerun changes nothing because the exercise already has a gallery`() {
        val (id, en) = seed()
        png("a.png", 10)
        manifest(en to listOf("a.png"))
        run()
        val galleryBefore = gallery(id)
        val before = mediaCount()

        val report = run()
        val dry = run(dryRun = true)

        assertEquals(listOf(ImportOutcome.SKIPPED), outcomes(report))
        assertEquals(listOf(ImportOutcome.SKIPPED), outcomes(dry), "a dry run says the same as a real run would")
        assertEquals(before, mediaCount())
        assertEquals(galleryBefore, gallery(id))
    }

    @Test
    fun `replace swaps the gallery for the new files`() {
        val (id, en) = seed()
        png("a.png", 10)
        manifest(en to listOf("a.png"))
        run()
        val old = gallery(id)
        png("n1.png", 50)
        png("n2.png", 120)
        manifest(en to listOf("n1.png", "n2.png"))

        val report = run(replace = true)

        assertEquals(listOf(ImportOutcome.IMPORTED), outcomes(report))
        val now = gallery(id)
        assertEquals(2, now.size)
        assertTrue(now.none { it in old })
    }

    @Test
    fun `a bad manifest is refused whole and nothing is uploaded, even for the exercises that are fine`() {
        val (good, goodEn) = seed()
        val (_, archivedEn) = seed(archived = true)
        png("a.png", 10)
        manifest(goodEn to listOf("a.png"), archivedEn to listOf("a.png"), "No such lift" to listOf("a.png", "missing.png"))
        val before = mediaCount()

        val report = run()

        assertTrue(!report.succeeded)
        assertEquals(3, report.problems.size, report.problems.toString())
        assertEquals(emptyList(), report.results)
        assertEquals(before, mediaCount())
        assertEquals(emptyList(), gallery(good))
    }

    @Test
    fun `a missing or unreadable manifest is a problem, not a crash`() {
        val report = run()
        assertTrue(report.problems.single().contains("manifest.json"), report.problems.toString())

        Files.writeString(dir.resolve("manifest.json"), "{ nope")
        assertTrue(run().problems.single().contains("not valid JSON"))
    }

    @Test
    fun `a manifest that is a symbolic link or larger than 1 MB is refused`() {
        Files.writeString(dir.resolve("real.json"), """{"exercises":[]}""")
        val linked = runCatching { Files.createSymbolicLink(dir.resolve("manifest.json"), dir.resolve("real.json")) }
        org.junit.jupiter.api.Assumptions.assumeTrue(linked.isSuccess, "this machine may not create symbolic links")

        assertTrue(run().problems.single().contains("symbolic link"))

        Files.delete(dir.resolve("manifest.json"))
        Files.writeString(dir.resolve("manifest.json"), """{"exercises":[]}""" + " ".repeat(1024 * 1024 + 1))
        assertTrue(run().problems.single().contains("larger than 1 MB"))
    }
}
