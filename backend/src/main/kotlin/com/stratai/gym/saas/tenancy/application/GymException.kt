package com.stratai.gym.saas.tenancy.application

/** Why a gym operation was refused. */
sealed class GymException(message: String) : RuntimeException(message) {
    /** The caller's role may not do it: the SUPERADMIN manages gyms and a gym's own admin edits its branding. */
    class NotAllowed : GymException("The caller's role may not do this")

    class NotFound : GymException("Gym not found")

    /** [message] is written for the caller and never contains request data. */
    class Invalid(message: String) : GymException(message)

    class CodeTaken : GymException("Gym code already taken")
}
