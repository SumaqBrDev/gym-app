package com.stratai.gym.saas.catalog.adapter.out.persistence

import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.catalog.application.ExerciseImageRepository
import com.stratai.gym.saas.catalog.domain.ExerciseGallery
import com.stratai.gym.saas.media.S3TestConfiguration
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserId
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataAccessException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate

/**
 * The `exercise_image` gallery against the real database (exercise-image-gallery: Gallery model, Media lifecycle):
 * row level security derived from the exercise, cascade on delete, and the media reference checker.
 */
@Import(TestcontainersConfiguration::class, S3TestConfiguration::class)
@SpringBootTest
class ExerciseImageRepositoryTest @Autowired constructor(
    private val images: ExerciseImageRepository,
    private val references: JdbcExerciseMediaReferences,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    private fun <T> asContext(ctx: TenantContext, block: () -> T): T? = TenantContextHolder.with(ctx) { tx.execute { block() } }

    private fun <T> asSystem(block: () -> T): T = checkNotNull(asContext(system, block))

    private fun asAdmin(gym: UUID) = TenantContext(GymId(gym), UserId(UUID.randomUUID()), Role.GYM_ADMIN)

    private fun seedGym(): UUID = asSystem {
        jdbc.queryForObject(
            "insert into gym (code, name, language, timezone, valid_until) values (?, 'Seed', 'en', 'UTC', current_date + 30) returning id",
            UUID::class.java, "g" + UUID.randomUUID().toString().replace("-", "").take(8),
        )!!
    }

    private val seededExercises = mutableListOf<UUID>()
    private val seededMedia = mutableListOf<UUID>()

    /** Removes what the test seeded, so global exercise counts of other tests are not polluted. */
    @AfterTest
    fun cleanUp() {
        asSystem {
            seededExercises.forEach { jdbc.update("delete from exercise where id = ?", it) }
            seededMedia.forEach { jdbc.update("delete from media_object where id = ?", it) }
        }
        seededExercises.clear()
        seededMedia.clear()
    }

    private fun seedExercise(gym: UUID?): UUID = UUID.randomUUID().also { id ->
        seededExercises += id
        asSystem {
            jdbc.update("insert into exercise (id, gym_id, muscle_group, equipment) values (?, ?, 'chest', 'other')", id, gym)
            jdbc.update("insert into exercise_translation (exercise_id, locale, name) values (?, 'en', 'Seeded')", id)
        }
    }

    private fun seedMedia(gym: UUID?): UUID = asSystem {
        jdbc.queryForObject(
            "insert into media_object (gym_id, storage_key, purpose, content_type, size_bytes, status) values (?, ?, 'EXERCISE_MEDIA', 'image/png', 1000, 'READY') returning id",
            UUID::class.java, gym, "x/${UUID.randomUUID()}",
        )!!
    }.also { seededMedia += it }

    private fun gallery(vararg ids: UUID) = ExerciseGallery.of(ids.toList())

    @Test
    fun `replace stores the images in order and a second replace swaps the whole gallery`() {
        val exercise = seedExercise(null)
        val (a, b, c) = List(3) { seedMedia(null) }

        asSystem { images.replace(exercise, gallery(a, b, c)) }
        assertEquals(listOf(a, b, c), asSystem { images.findByExercises(setOf(exercise)) }[exercise])

        asSystem { images.replace(exercise, gallery(c, a)) }
        assertEquals(listOf(c, a), asSystem { images.findByExercises(setOf(exercise)) }[exercise])

        asSystem { images.replace(exercise, gallery()) }
        assertTrue(asSystem { images.findByExercises(setOf(exercise)) }[exercise].isNullOrEmpty())
    }

    @Test
    fun `a gym reads the gallery of a global exercise but cannot write it, and never sees another gym's gallery`() {
        val gymA = seedGym()
        val gymB = seedGym()
        val global = seedExercise(null)
        val custom = seedExercise(gymA)
        val globalMedia = seedMedia(null)
        val customMedia = seedMedia(gymA)
        asSystem { images.replace(global, gallery(globalMedia)); images.replace(custom, gallery(customMedia)) }

        assertEquals(listOf(globalMedia), asContext(asAdmin(gymA)) { images.findByExercises(setOf(global)) }!![global])
        assertEquals(listOf(customMedia), asContext(asAdmin(gymA)) { images.findByExercises(setOf(custom)) }!![custom])
        assertTrue(asContext(asAdmin(gymB)) { images.findByExercises(setOf(custom)) }!!.isEmpty(), "another gym sees nothing")

        assertFailsWith<DataAccessException> { asContext(asAdmin(gymA)) { images.replace(global, gallery(seedMedia(gymA))) } }
        assertEquals(listOf(globalMedia), asSystem { images.findByExercises(setOf(global)) }[global])
    }

    @Test
    fun `positions are limited to 1 to 3 and a media appears once per exercise`() {
        val exercise = seedExercise(null)
        val media = seedMedia(null)
        assertFailsWith<DataIntegrityViolationException> {
            asSystem { jdbc.update("insert into exercise_image (exercise_id, position, media_id) values (?, 4, ?)", exercise, media) }
        }
        asSystem { jdbc.update("insert into exercise_image (exercise_id, position, media_id) values (?, 1, ?)", exercise, media) }
        assertFailsWith<DataIntegrityViolationException> {
            asSystem { jdbc.update("insert into exercise_image (exercise_id, position, media_id) values (?, 2, ?)", exercise, media) }
        }
    }

    @Test
    fun `deleting a custom exercise removes its gallery and releases the media`() {
        val gym = seedGym()
        val exercise = seedExercise(gym)
        val media = seedMedia(gym)
        asSystem { images.replace(exercise, gallery(media)) }
        assertEquals(setOf(media), asSystem { references.referenced(setOf(media)) })

        asSystem { jdbc.update("delete from exercise where id = ?", exercise) }

        assertTrue(asSystem { references.referenced(setOf(media)) }.isEmpty())
        assertEquals(0, asSystem { jdbc.queryForObject("select count(*) from exercise_image where exercise_id = ?", Int::class.java, exercise) })
    }

    @Test
    fun `the checker protects gallery media and media replaced out of a gallery is no longer referenced`() {
        val exercise = seedExercise(null)
        val (kept, replaced, unrelated) = List(3) { seedMedia(null) }
        asSystem { images.replace(exercise, gallery(kept, replaced)) }
        assertEquals(setOf(kept, replaced), asSystem { references.referenced(setOf(kept, replaced, unrelated)) })

        asSystem { images.replace(exercise, gallery(kept)) }

        assertEquals(setOf(kept), asSystem { references.referenced(setOf(kept, replaced, unrelated)) })
    }

    @Test
    fun `a gym admin replaces the gallery of its own custom exercise`() {
        val gym = seedGym()
        val exercise = seedExercise(gym)
        val (a, b) = List(2) { seedMedia(gym) }

        asContext(asAdmin(gym)) { images.replace(exercise, gallery(a, b)) }
        asContext(asAdmin(gym)) { images.replace(exercise, gallery(b)) }

        assertEquals(listOf(b), asSystem { images.findByExercises(setOf(exercise)) }[exercise])
    }

    @Test
    fun `a gym cannot write the gallery of another gym's exercise`() {
        val gymA = seedGym()
        val gymB = seedGym()
        val foreign = seedExercise(gymB)
        val media = seedMedia(gymA)

        assertFailsWith<DataAccessException> { asContext(asAdmin(gymA)) { images.replace(foreign, gallery(media)) } }

        assertTrue(asSystem { images.findByExercises(setOf(foreign)) }.isEmpty())
    }

    @Test
    fun `a gallery cannot point at media of another gym or at global media from a custom exercise`() {
        val gymA = seedGym()
        val gymB = seedGym()
        val custom = seedExercise(gymA)
        val global = seedExercise(null)

        assertFailsWith<DataAccessException> { asContext(asAdmin(gymA)) { images.replace(custom, gallery(seedMedia(gymB))) } }
        assertFailsWith<DataAccessException> { asContext(asAdmin(gymA)) { images.replace(custom, gallery(seedMedia(null))) } }
        assertFailsWith<DataAccessException> { asSystem { images.replace(global, gallery(seedMedia(gymA))) } }
        assertFailsWith<DataAccessException> { asSystem { images.replace(custom, gallery(seedMedia(gymB))) } }

        assertTrue(asSystem { images.findByExercises(setOf(custom, global)) }.isEmpty())
    }

    @Test
    fun `concurrent replaces of one exercise are serialized`() {
        val exercise = seedExercise(null)
        val first = List(3) { seedMedia(null) }
        val second = List(2) { seedMedia(null) }
        val pool = Executors.newFixedThreadPool(2)
        try {
            val results = pool.invokeAll(listOf(first, second).map { g -> Callable { asSystem { images.replace(exercise, gallery(*g.toTypedArray())) } } })
            results.forEach { it.get() }
        } finally {
            pool.shutdown()
        }

        val stored = asSystem { images.findByExercises(setOf(exercise)) }[exercise]
        assertTrue(stored == first || stored == second, "one whole gallery wins, never a mix: $stored")
    }
}
