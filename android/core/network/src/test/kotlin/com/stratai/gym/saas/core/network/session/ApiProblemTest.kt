package com.stratai.gym.saas.core.network.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ApiProblemTest {
    @Test
    fun `parses a problem+json body ignoring members it does not know`() {
        val body = """{"type":"about:blank","title":"Blocked","status":403,"detail":"d","code":"GYM_EXPIRED","extra":1}"""
        val problem = ApiProblem.parse(body)
        assertEquals(ApiProblem(type = "about:blank", title = "Blocked", status = 403, detail = "d", code = "GYM_EXPIRED"), problem)
    }

    @Test
    fun `returns null for a body that is not a problem`() {
        assertNull(ApiProblem.parse("not json"))
        assertNull(ApiProblem.parse("""{"title":"no code"}"""))
        assertNull(ApiProblem.parse(""))
    }

    @Test
    fun `an unknown code is kept as is`() {
        assertEquals("SOMETHING_NEW", ApiProblem.parse("""{"type":"t","title":"x","status":409,"code":"SOMETHING_NEW"}""")?.code)
    }
}
