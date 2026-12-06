package com.stratai.gym.saas.tenancy.application

/** Why a platform gym operation was refused. */
sealed class GymException(message: String) : RuntimeException(message) {
    /** The caller is not the SUPERADMIN. */
    class NotAllowed : GymException("Only the superadmin manages gyms")

    class NotFound : GymException("Gym not found")

    /** [message] is written for the caller and never contains request data. */
    class Invalid(message: String) : GymException(message)

    class CodeTaken : GymException("Gym code already taken")
}
