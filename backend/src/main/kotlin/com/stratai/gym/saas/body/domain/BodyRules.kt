package com.stratai.gym.saas.body.domain

import java.math.BigDecimal

/** The plausible values of body data (body-tracking: Body data, assumption A1) and how many decimals are kept. */
object BodyRules {
    private val HEIGHT_CM = BigDecimal(80)..BigDecimal(250)
    private val WEIGHT_KG = BigDecimal(20)..BigDecimal(400)
    private const val MAX_DECIMALS = 2

    /** Why [value] is not acceptable as a height, or null when it is. */
    fun heightProblem(value: BigDecimal): String? = problem(value, HEIGHT_CM, "heightCm")

    /** Why [value] is not acceptable as a weight named [field], or null when it is. */
    fun weightProblem(value: BigDecimal, field: String): String? = problem(value, WEIGHT_KG, field)

    private fun problem(value: BigDecimal, range: ClosedRange<BigDecimal>, field: String): String? = when {
        value.stripTrailingZeros().scale() > MAX_DECIMALS -> "$field can have at most $MAX_DECIMALS decimals"
        value !in range -> "$field must be between ${range.start} and ${range.endInclusive}"
        else -> null
    }
}
