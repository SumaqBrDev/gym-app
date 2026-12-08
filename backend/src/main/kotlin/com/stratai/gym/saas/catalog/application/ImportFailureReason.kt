package com.stratai.gym.saas.catalog.application

import com.stratai.gym.saas.media.api.MediaImportException
import com.stratai.gym.saas.shared.ConnectionDetailsRedactor
import java.io.IOException
import java.sql.SQLException

/**
 * The reason printed next to a FAILED exercise so an operator can diagnose it. It carries the failure kind and a safe
 * detail (a storage error code and status, a SQLState, a root cause class) and never an exception message that could
 * hold a credential, a URL or a key; the only messages included are the ones this application wrote. Every printed piece
 * is stripped of control characters (a value must not forge a line of the report), redacted, and the whole reason is
 * capped at [MAX_LENGTH] characters.
 */
internal object ImportFailureReason {
    const val MAX_LENGTH = 200

    fun of(error: Throwable): String = describe(error).take(MAX_LENGTH)

    private fun describe(error: Throwable): String = when (error) {
        is MediaImportException -> "MediaImportException: ${safe(error.message)}" + (error.detail?.let { " (${safe(it)})" } ?: "")
        is ExerciseException -> "ExerciseException: ${safe(error.message)}"
        else -> {
            val kind = error.javaClass.simpleName
            val chain = causes(error)
            val sqlState = chain.filterIsInstance<SQLException>().flatMap { sqlExceptions(it) }.firstNotNullOfOrNull { it.sqlState }
            val root = chain.last()
            when {
                sqlState != null -> "$kind (SQLState ${safe(sqlState)})"
                root !== error && error is IOException -> "$kind: ${root.javaClass.simpleName}"
                else -> kind
            }
        }
    }

    private fun safe(text: String?): String = ConnectionDetailsRedactor.redact(text.orEmpty().filterNot { it.isISOControl() })

    private fun causes(error: Throwable): List<Throwable> = generateSequence(error) { it.cause?.takeIf { cause -> cause !== it } }.toList()

    /** [head] and the exceptions chained after it with `getNextException`. */
    private fun sqlExceptions(head: SQLException): List<SQLException> = generateSequence(head) { it.nextException?.takeIf { next -> next !== it } }.toList()
}
