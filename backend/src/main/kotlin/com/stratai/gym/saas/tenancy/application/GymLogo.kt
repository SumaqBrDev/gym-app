package com.stratai.gym.saas.tenancy.application

import com.stratai.gym.saas.media.api.MediaPurpose
import com.stratai.gym.saas.media.api.MediaReader
import com.stratai.gym.saas.shared.GymId
import java.util.UUID

/**
 * A logo is linked only when it is a completed GYM_LOGO of the very gym. A missing media, another gym's media (invisible
 * to a gym admin through row level security) and a media of another purpose or still pending all look the same.
 */
internal fun MediaReader.requireLogoOf(gymId: GymId, mediaId: UUID) {
    val media = find(mediaId)
    if (media == null || !media.ready || media.purpose != MediaPurpose.GYM_LOGO || media.gymId != gymId) {
        throw GymException.Invalid("logoMediaId must be a completed logo of this gym")
    }
}
