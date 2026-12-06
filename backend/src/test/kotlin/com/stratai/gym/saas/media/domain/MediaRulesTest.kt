package com.stratai.gym.saas.media.domain

import com.stratai.gym.saas.media.api.MediaPurpose
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Who may upload what, which types and sizes each purpose accepts, and where the object is stored. */
class MediaRulesTest {

    private val mib = 1024L * 1024

    @Test
    fun `each purpose is uploaded by its own role and lands in its own scope`() {
        assertEquals(UploadScope.GYM, MediaRules.scopeFor(MediaPurpose.GYM_LOGO, Role.GYM_ADMIN))
        assertEquals(UploadScope.GYM, MediaRules.scopeFor(MediaPurpose.EXERCISE_MEDIA, Role.GYM_ADMIN))
        assertEquals(UploadScope.GLOBAL, MediaRules.scopeFor(MediaPurpose.EXERCISE_MEDIA, Role.SUPERADMIN))
        assertEquals(UploadScope.GYM, MediaRules.scopeFor(MediaPurpose.PROGRESS_PHOTO, Role.MEMBER))
        assertEquals(UploadScope.GYM, MediaRules.scopeFor(MediaPurpose.AVATAR, Role.MEMBER))
    }

    @Test
    fun `every other role and purpose combination is refused`() {
        val allowed = setOf(
            MediaPurpose.GYM_LOGO to Role.GYM_ADMIN,
            MediaPurpose.EXERCISE_MEDIA to Role.GYM_ADMIN,
            MediaPurpose.EXERCISE_MEDIA to Role.SUPERADMIN,
            MediaPurpose.PROGRESS_PHOTO to Role.MEMBER,
            MediaPurpose.AVATAR to Role.MEMBER,
        )
        for (purpose in MediaPurpose.entries) for (role in Role.entries) {
            if (purpose to role !in allowed) assertNull(MediaRules.scopeFor(purpose, role), "$purpose by $role")
        }
    }

    @Test
    fun `a logo is a png, jpeg or webp of at most 2 MB`() {
        listOf("image/png", "image/jpeg", "image/webp").forEach { assertEquals(2 * mib, MediaRules.maxSize(MediaPurpose.GYM_LOGO, it)) }
        listOf("image/gif", "video/mp4", "image/svg+xml", "text/html", "IMAGE/PNG", "image/png; charset=x").forEach {
            assertNull(MediaRules.maxSize(MediaPurpose.GYM_LOGO, it), it)
        }
    }

    @Test
    fun `a progress photo is a jpeg, png or webp of at most 8 MB`() {
        listOf("image/png", "image/jpeg", "image/webp").forEach { assertEquals(8 * mib, MediaRules.maxSize(MediaPurpose.PROGRESS_PHOTO, it)) }
        assertNull(MediaRules.maxSize(MediaPurpose.PROGRESS_PHOTO, "image/gif"))
        assertNull(MediaRules.maxSize(MediaPurpose.PROGRESS_PHOTO, "video/mp4"))
    }

    @Test
    fun `an avatar is an image of at most 5 MB`() {
        listOf("image/png", "image/jpeg", "image/webp").forEach { assertEquals(5 * mib, MediaRules.maxSize(MediaPurpose.AVATAR, it)) }
        assertNull(MediaRules.maxSize(MediaPurpose.AVATAR, "video/mp4"))
    }

    @Test
    fun `exercise media is an mp4 video of at most 50 MB or an image or animation of at most 5 MB`() {
        assertEquals(50 * mib, MediaRules.maxSize(MediaPurpose.EXERCISE_MEDIA, "video/mp4"))
        listOf("image/png", "image/jpeg", "image/webp", "image/gif").forEach { assertEquals(5 * mib, MediaRules.maxSize(MediaPurpose.EXERCISE_MEDIA, it)) }
        assertNull(MediaRules.maxSize(MediaPurpose.EXERCISE_MEDIA, "video/webm"))
        assertNull(MediaRules.maxSize(MediaPurpose.EXERCISE_MEDIA, "application/pdf"))
    }

    @Test
    fun `a gym key is prefixed with the gym and a global key with global`() {
        val gym = GymId(UUID.randomUUID())
        val id = UUID.randomUUID()

        assertEquals("gym/$gym/gym_logo/$id", MediaRules.storageKey(gym, MediaPurpose.GYM_LOGO, id))
        assertEquals("gym/$gym/progress_photo/$id", MediaRules.storageKey(gym, MediaPurpose.PROGRESS_PHOTO, id))
        assertEquals("global/exercise_media/$id", MediaRules.storageKey(null, MediaPurpose.EXERCISE_MEDIA, id))
    }
}
