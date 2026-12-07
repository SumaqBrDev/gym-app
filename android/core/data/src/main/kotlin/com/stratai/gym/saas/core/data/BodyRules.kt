package com.stratai.gym.saas.core.data

import java.math.BigDecimal

enum class BodyField { HEIGHT, START_WEIGHT, CURRENT_WEIGHT, TARGET_WEIGHT }

enum class FieldError { INVALID, OUT_OF_RANGE, TOO_MANY_DECIMALS }

/** What the member typed, one text per field. */
data class BodyInput(val height: String, val start: String, val current: String, val target: String)

/** The fields to send. A null field stays as it is on the server (the contract reads null as "unchanged"). */
data class BodyChanges(
    val heightCm: BigDecimal? = null,
    val startWeightKg: BigDecimal? = null,
    val currentWeightKg: BigDecimal? = null,
    val targetWeightKg: BigDecimal? = null,
) {
    val isEmpty: Boolean get() = heightCm == null && startWeightKg == null && currentWeightKg == null && targetWeightKg == null
}

sealed interface DraftResult {
    data class Valid(val changes: BodyChanges) : DraftResult

    data class Invalid(val errors: Map<BodyField, FieldError>) : DraftResult
}

sealed interface PhotoWeight {
    data object Absent : PhotoWeight

    data class Valid(val kg: BigDecimal) : PhotoWeight

    data class Rejected(val error: FieldError) : PhotoWeight
}

/** The checks the server makes on body data (height 80-250 cm, weights 20-400 kg, two decimals), done before the call. */
object BodyRules {
    private val HEIGHT = BigDecimal(80)..BigDecimal(250)
    private val WEIGHT = BigDecimal(20)..BigDecimal(400)
    private val NUMBER = Regex("""\d+(\.\d+)?""")

    /** Compares [input] with [original] and keeps only the fields that changed. A blank field is left as it is. */
    fun validate(original: BodyData, input: BodyInput): DraftResult {
        val errors = mutableMapOf<BodyField, FieldError>()
        fun read(field: BodyField, text: String, range: ClosedRange<BigDecimal>, saved: BigDecimal?): BigDecimal? {
            val value = when (val parsed = parse(text, range)) {
                is Parsed.Value -> parsed.number
                is Parsed.Error -> { errors[field] = parsed.error; null }
                Parsed.Blank -> null
            }
            return value?.takeIf { saved == null || it.compareTo(saved) != 0 }
        }
        val changes = BodyChanges(
            heightCm = read(BodyField.HEIGHT, input.height, HEIGHT, original.heightCm),
            startWeightKg = read(BodyField.START_WEIGHT, input.start, WEIGHT, original.startWeightKg),
            currentWeightKg = read(BodyField.CURRENT_WEIGHT, input.current, WEIGHT, original.currentWeightKg),
            targetWeightKg = read(BodyField.TARGET_WEIGHT, input.target, WEIGHT, original.targetWeightKg),
        )
        return if (errors.isEmpty()) DraftResult.Valid(changes) else DraftResult.Invalid(errors)
    }

    /** The optional weight that goes with a new photo. */
    fun photoWeight(text: String): PhotoWeight = when (val parsed = parse(text, WEIGHT)) {
        Parsed.Blank -> PhotoWeight.Absent
        is Parsed.Value -> PhotoWeight.Valid(parsed.number)
        is Parsed.Error -> PhotoWeight.Rejected(parsed.error)
    }

    private sealed interface Parsed {
        data object Blank : Parsed

        data class Value(val number: BigDecimal) : Parsed

        data class Error(val error: FieldError) : Parsed
    }

    private fun parse(text: String, range: ClosedRange<BigDecimal>): Parsed {
        val clean = text.trim().replace(',', '.')
        if (clean.isEmpty()) return Parsed.Blank
        if (!NUMBER.matches(clean)) return Parsed.Error(FieldError.INVALID)
        val number = BigDecimal(clean)
        return when {
            number.stripTrailingZeros().scale() > 2 -> Parsed.Error(FieldError.TOO_MANY_DECIMALS)
            number < range.start || number > range.endInclusive -> Parsed.Error(FieldError.OUT_OF_RANGE)
            else -> Parsed.Value(number)
        }
    }
}
