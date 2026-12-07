package com.stratai.gym.saas.body.adapter.`in`.web

import java.math.BigDecimal
import tools.jackson.core.JsonParser
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.ValueDeserializer

/**
 * Reads a decimal only from a JSON number. Jackson would also accept `"70"` for a number; the contract types these
 * properties as numbers, so a string is a malformed request. Local to the DTOs that opt in with `@JsonDeserialize`.
 */
class StrictNumber : ValueDeserializer<BigDecimal>() {
    override fun deserialize(p: JsonParser, ctxt: DeserializationContext): BigDecimal {
        if (!p.currentToken().isNumeric) return ctxt.handleUnexpectedToken(BigDecimal::class.java, p) as BigDecimal
        return p.decimalValue
    }
}
