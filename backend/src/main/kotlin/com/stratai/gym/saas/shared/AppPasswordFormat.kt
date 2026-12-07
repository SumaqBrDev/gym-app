package com.stratai.gym.saas.shared

/**
 * How the runtime role password travels to the server in `ALTER ROLE ... PASSWORD`.
 *
 * Either way PostgreSQL stores a SCRAM-SHA-256 verifier (`password_encryption=scram-sha-256`); the difference is only
 * what the statement carries.
 */
enum class AppPasswordFormat(val propertyValue: String) {
    /** A SCRAM-SHA-256 verifier computed client-side, so the server never receives the secret. Default. */
    SCRAM_VERIFIER("scram-verifier"),

    /** The secret itself, for managed servers that refuse verifiers (Neon). Use only over TLS (`sslmode=require`). */
    PLAINTEXT("plaintext");

    companion object {
        const val PROPERTY = "gym.database.app-password-format"

        /** @throws IllegalArgumentException with the accepted values when [value] is not one of them. */
        fun parse(value: String): AppPasswordFormat {
            require(value.isNotBlank()) {
                "DB_APP_PASSWORD_FORMAT ($PROPERTY) is set but empty: unset it or use one of: " +
                    entries.joinToString { it.propertyValue }
            }
            return entries.firstOrNull { it.propertyValue == value.trim() }
                ?: throw IllegalArgumentException(
                    "Invalid value for $PROPERTY (DB_APP_PASSWORD_FORMAT); expected one of: " +
                        entries.joinToString { it.propertyValue },
                )
        }
    }
}
