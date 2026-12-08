package com.stratai.gym.saas.catalog.application

import com.stratai.gym.saas.media.api.MediaImportException
import com.stratai.gym.saas.shared.ConnectionDetailsRedactor
import java.sql.SQLException

/**
 * The reason printed next to a FAILED exercise so an operator can diagnose it. It carries the failure kind and a safe
 * detail (a storage error code and status, a SQLState, a root cause class) and never an exception message that could
 * hold a credential, a URL or a key; the only messages included are the ones this application wrote, and those are redacted.
 */
internal object ImportFailureReason {
    fun of(error: Throwable): String = when (error) {
        is MediaImportException -> "MediaImportException: ${ConnectionDetailsRedactor.redact(error.message.orEmpty())}" + (error.detail?.let { " ($it)" } ?: "")
        is ExerciseException -> "ExerciseException: ${ConnectionDetailsRedactor.redact(error.message.orEmpty())}"
        else -> {
            val kind = error.javaClass.simpleName
            val sqlState = generateSequence(error) { it.cause?.takeIf { cause -> cause !== it } }.filterIsInstance<SQLException>().mapNotNull { it.sqlState }.firstOrNull()
            val root = generateSequence(error) { it.cause?.takeIf { cause -> cause !== it } }.last()
            when {
                sqlState != null -> "$kind (SQLState $sqlState)"
                root !== error && error is java.io.IOException -> "$kind: ${root.javaClass.simpleName}"
                else -> kind
            }
        }
    }
}
