package com.stratai.gym.saas.shared

/**
 * A gym's status or validity changed. Kept in the shared kernel so the module that changes gyms
 * and the modules that cache what they know about them need no dependency on each other.
 */
data class GymStatusChanged(val gymId: GymId)

/** A user's role, status or password flag changed; cached views of that user must be dropped. */
data class UserChanged(val userId: UserId)

/** A member and their account were deleted; whatever else holds data owned by the member (body data, photos) must remove it. */
data class MemberDeleted(val userId: UserId, val gymId: GymId)
