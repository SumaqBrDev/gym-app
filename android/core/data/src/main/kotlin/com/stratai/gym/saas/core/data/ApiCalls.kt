package com.stratai.gym.saas.core.data

import java.io.IOException
import kotlinx.serialization.SerializationException
import retrofit2.Response

/**
 * Runs a call and classifies the answer. A success may carry no body (204), hence the nullable value. A refused
 * write marks the member expired; a successful write proves the membership is active, a read proves nothing.
 */
internal suspend fun <A> MembershipStatus.send(memberId: String, write: Boolean, request: suspend () -> Response<A>): DataResult<A?> {
    val result = call(request)
    when {
        result is DataResult.Success -> if (write) markActive(memberId)
        result is DataResult.Failure && result.reason == FailureReason.MEMBERSHIP_EXPIRED -> markExpired(memberId)
    }
    return result
}

/**
 * Runs a call and classifies the answer, for callers that have no member whose membership could be judged. A caller for
 * which a 404 is an expected answer (a read of something that may be gone) passes [missingIsNotFound].
 */
internal suspend fun <A> call(request: suspend () -> Response<A>): DataResult<A?> = call(false, request)

/** As above; with [missingIsNotFound] a 404 is [FailureReason.NOT_FOUND]. */
internal suspend fun <A> call(missingIsNotFound: Boolean, request: suspend () -> Response<A>): DataResult<A?> = try {
    val response = request()
    if (response.isSuccessful) {
        DataResult.Success(response.body())
    } else {
        DataResult.Failure(if (missingIsNotFound && response.code() == 404) FailureReason.NOT_FOUND else failureFor(response.code(), response.errorBody()?.string()))
    }
} catch (_: IOException) {
    DataResult.Failure(FailureReason.NETWORK)
} catch (_: SerializationException) {
    DataResult.Failure(FailureReason.NETWORK)
}

/** Maps a success that must carry a body; an empty one is a failure. */
internal fun <A, T> DataResult<A?>.require(map: (A) -> T): DataResult<T> = when (this) {
    is DataResult.Failure -> this
    is DataResult.Success -> value?.let { DataResult.Success(map(it)) } ?: DataResult.Failure(FailureReason.OTHER)
}
