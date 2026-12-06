package com.stratai.gym.saas.tenancy.domain

/** Login name unique within a gym: 3 to 30 lowercase letters, digits or dots (no `_`). */
@JvmInline
value class Username private constructor(val value: String) {
    override fun toString(): String = value

    companion object {
        private val FORMAT = Regex("^[a-z0-9.]{3,30}$")

        /** Trims and lowercases [raw], then validates it. */
        fun of(raw: String): Username {
            val username = raw.trim().lowercase()
            require(FORMAT.matches(username)) { "Username must be 3-30 lowercase letters, digits or dots" }
            return Username(username)
        }
    }
}
