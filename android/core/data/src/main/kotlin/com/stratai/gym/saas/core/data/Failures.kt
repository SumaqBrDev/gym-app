package com.stratai.gym.saas.core.data

import com.stratai.gym.saas.core.network.session.ApiProblem

/** Maps an error answer to a failure. The stable problem `code` decides, never the title or detail. */
fun failureFor(status: Int, body: String?): FailureReason = when (body?.let(ApiProblem::parse)?.code) {
    "MEMBERSHIP_EXPIRED" -> if (status == 403) FailureReason.MEMBERSHIP_EXPIRED else FailureReason.OTHER
    "LOG_DATE_NOT_ALLOWED" -> if (status == 422) FailureReason.LOG_DATE_NOT_ALLOWED else FailureReason.OTHER
    "TOO_MANY_PENDING_UPLOADS" -> if (status == 429) FailureReason.TOO_MANY_PENDING_UPLOADS else FailureReason.OTHER
    else -> if (status == 409) FailureReason.CONFLICT else if (status >= 500) FailureReason.SERVER else FailureReason.OTHER
}
