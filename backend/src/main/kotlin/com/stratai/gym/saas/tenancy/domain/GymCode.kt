package com.stratai.gym.saas.tenancy.domain

/**
 * Immutable, platform-unique gym identifier: 3 to 20 lowercase alphanumerics. It never contains
 * `_`, so the `{gymCode}_{username}` login name splits unambiguously. `platform` is reserved for
 * the superadmin pseudo-gym.
 */
@JvmInline
value class GymCode private constructor(val value: String) {
    override fun toString(): String = value

    companion object {
        const val RESERVED = "platform"
        private val FORMAT = Regex("^[a-z0-9]{3,20}$")

        /** Trims and lowercases [raw] so uniqueness is case-insensitive, then validates it. */
        fun of(raw: String): GymCode {
            val code = raw.trim().lowercase()
            require(FORMAT.matches(code)) { "Gym code must be 3-20 lowercase letters or digits" }
            require(code != RESERVED) { "Gym code '$RESERVED' is reserved" }
            return GymCode(code)
        }
    }
}
