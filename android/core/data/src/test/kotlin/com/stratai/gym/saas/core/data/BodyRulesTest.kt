package com.stratai.gym.saas.core.data

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BodyRulesTest {
    private val none = BodyData(null, null, null, null, null, null)
    private val saved = BodyData(BigDecimal("175.5"), BigDecimal("82"), BigDecimal("80.25"), BigDecimal("75"), null, null)

    private fun valid(original: BodyData, input: BodyInput) = (BodyRules.validate(original, input) as DraftResult.Valid).changes

    private fun errors(original: BodyData, input: BodyInput) = (BodyRules.validate(original, input) as DraftResult.Invalid).errors

    @Test
    fun `only the fields that differ from what is saved are sent`() {
        val changes = valid(saved, BodyInput("175.50", "82", "79.5", "75.0"))
        assertNull(changes.heightCm)
        assertNull(changes.startWeightKg)
        assertEquals(BigDecimal("79.5"), changes.currentWeightKg)
        assertNull(changes.targetWeightKg)
    }

    @Test
    fun `nothing typed or nothing changed is an empty change`() {
        assertTrue(valid(none, BodyInput("", " ", "", "")).isEmpty)
        assertTrue(valid(saved, BodyInput("175.5", "82", "80.25", "75")).isEmpty)
    }

    @Test
    fun `a blank field never clears a saved value because the contract has no way to clear`() {
        assertTrue(valid(saved, BodyInput("", "", "", "")).isEmpty)
    }

    @Test
    fun `a comma is accepted as the decimal separator`() {
        assertEquals(BigDecimal("70.5"), valid(none, BodyInput("", "", "70,5", "")).currentWeightKg)
    }

    @Test
    fun `limits are inclusive`() {
        val low = valid(none, BodyInput("80", "20", "20", "20"))
        assertEquals(BigDecimal("80"), low.heightCm)
        val high = valid(none, BodyInput("250", "400", "400", "400"))
        assertEquals(BigDecimal("400"), high.targetWeightKg)
    }

    @Test
    fun `out of range values are reported per field`() {
        val found = errors(none, BodyInput("79.99", "19.9", "400.01", "250"))
        assertEquals(mapOf(BodyField.HEIGHT to FieldError.OUT_OF_RANGE, BodyField.START_WEIGHT to FieldError.OUT_OF_RANGE, BodyField.CURRENT_WEIGHT to FieldError.OUT_OF_RANGE), found)
    }

    @Test
    fun `more than two decimals and non numbers are rejected`() {
        val found = errors(none, BodyInput("170.123", "abc", "1e2", "-5"))
        assertEquals(FieldError.TOO_MANY_DECIMALS, found[BodyField.HEIGHT])
        assertEquals(FieldError.INVALID, found[BodyField.START_WEIGHT])
        assertEquals(FieldError.INVALID, found[BodyField.CURRENT_WEIGHT])
        assertEquals(FieldError.INVALID, found[BodyField.TARGET_WEIGHT])
    }

    @Test
    fun `trailing zeros past two decimals are not extra precision`() {
        assertEquals(BigDecimal("70.5"), valid(none, BodyInput("", "", "70.500", "")).currentWeightKg?.stripTrailingZeros())
    }

    @Test
    fun `an optional photo weight follows the weight limits`() {
        assertEquals(PhotoWeight.Absent, BodyRules.photoWeight(" "))
        assertEquals(PhotoWeight.Valid(BigDecimal("71.2")), BodyRules.photoWeight("71,2"))
        assertEquals(PhotoWeight.Rejected(FieldError.OUT_OF_RANGE), BodyRules.photoWeight("19"))
        assertEquals(PhotoWeight.Rejected(FieldError.INVALID), BodyRules.photoWeight("x"))
    }
}
