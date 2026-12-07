package com.stratai.gym.saas.tenancy.domain

/**
 * Login name unique within a gym: 3 to 30 lowercase letters, digits or hyphens, starting and ending with a letter or
 * digit. Clerk stores it as `{gymCode}_{username}` and only accepts letters, digits, `-` and `_`, so there are no dots,
 * and `_` stays reserved as the separator. A leading or trailing hyphen is refused to keep logins unambiguous when
 * read aloud or typed next to the separator (`gym_-ana`); it is a product choice, not a Clerk limit.
 */
@JvmInline
value class Username private constructor(val value: String) {
    override fun toString(): String = value

    companion object {
        private val FORMAT = Regex("^[a-z0-9][a-z0-9-]{1,28}[a-z0-9]$")

        /** Trims and lowercases [raw], then validates it. */
        fun of(raw: String): Username {
            val username = raw.trim().lowercase()
            require(FORMAT.matches(username)) { "Username must be 3-30 lowercase letters, digits or hyphens, not starting or ending with a hyphen" }
            return Username(username)
        }
    }
}
