package com.stratai.gym.saas.identity.adapter.`in`.web

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.identity.application.CreateUserResult
import com.stratai.gym.saas.identity.application.FakeIdentityProvider
import com.stratai.gym.saas.identity.application.GenerousRegistrationLimits
import com.stratai.gym.saas.identity.application.ProvisionUserUseCaseTest
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.time.Instant
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate

/**
 * `POST /registrations` through the real security chain and database, with a scripted Clerk (member-self-registration:
 * Public registration request, Uniform registration refusal, Registration abuse controls, Registration idempotency,
 * Password handling).
 */
@ExtendWith(OutputCaptureExtension::class)
@Import(TestcontainersConfiguration::class, ProvisionUserUseCaseTest.Fakes::class, GenerousRegistrationLimits::class)
@AutoConfigureMockMvc
@SpringBootTest
class RegistrationEndpointsTest @Autowired constructor(
    private val mvc: MockMvc,
    private val jwks: WireMockServer,
    private val clerk: FakeIdentityProvider,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    @AfterTest
    fun reset() = clerk.reset()

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    private fun unique(prefix: String) = prefix + UUID.randomUUID().toString().replace("-", "").take(8)

    private fun seedGym(enabled: Boolean = true): String {
        val code = unique("g")
        asSystem {
            jdbc.update(
                "insert into gym (code, name, language, timezone, valid_until, member_self_registration) values (?, ?, 'en', 'UTC', current_date + 30, ?)",
                code, code, enabled,
            )
        }
        return code
    }

    private fun body(code: String, username: String = unique("m"), password: String? = "my-own-passphrase", extra: String = "") =
        """{"gymCode":"$code","username":"$username","displayName":"Ana Silva"${password?.let { ""","password":"$it"""" }.orEmpty()}$extra}"""

    private fun register(content: String, key: String? = UUID.randomUUID().toString(), configure: (org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder) -> Unit = {}): ResultActions =
        mvc.perform(
            post("/registrations").contentType(MediaType.APPLICATION_JSON).content(content)
                .apply { key?.let { header("Idempotency-Key", it) } }
                .also(configure),
        )

    private fun rowCount(code: String) = checkNotNull(
        asSystem { jdbc.queryForObject("select count(*) from app_user u join gym g on g.id = u.gym_id where g.code = ?", Int::class.java, code) },
    )

    @Test
    fun `a registration is 201 awaiting approval, no-store and without the password`() {
        val code = seedGym()
        val username = unique("m")

        register(body(code, username))
            .andExpect(status().isCreated)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.status").value("AWAITING_APPROVAL"))
            .andExpect(jsonPath("$.userId").isNotEmpty)
            .andExpect(jsonPath("$.password").doesNotExist())
            .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("my-own-passphrase"))))

        assertEquals("${code}_$username", clerk.created.single().first)
        assertEquals(
            "AWAITING_APPROVAL" to false,
            asSystem {
                jdbc.queryForObject("select status || '|' || must_change_password from app_user where username = ?", String::class.java, username)
                    ?.split("|")?.let { it[0] to it[1].toBooleanStrict() }
            },
        )
    }

    @Test
    fun `a role in the body is ignored and only a member results`() {
        val code = seedGym()
        val username = unique("m")

        register(body(code, username, extra = ""","role":"GYM_ADMIN"""")).andExpect(status().isCreated)

        assertEquals("MEMBER", asSystem { jdbc.queryForObject("select role from app_user where username = ?", String::class.java, username) })
    }

    @Test
    fun `a bad or expired bearer token does not matter because the chain never reads it`() {
        val code = seedGym()
        val expired = TestJwts.token(jwks.baseUrl(), expiresAt = Instant.now().minusSeconds(600))

        register(body(code)) { it.header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt") }.andExpect(status().isCreated)
        register(body(code)) { it.header(HttpHeaders.AUTHORIZATION, "Bearer $expired") }.andExpect(status().isCreated)
        register(body(code)) { it.header(HttpHeaders.AUTHORIZATION, "Basic whatever") }.andExpect(status().isCreated)
    }

    @Test
    fun `every other route still needs a token`() {
        mvc.perform(post("/users").contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnauthorized)
        mvc.perform(get("/me")).andExpect(status().isUnauthorized)
        mvc.perform(post("/registrations/").contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnauthorized)
        mvc.perform(post("/registrationsx").contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnauthorized)
        mvc.perform(get("/registrations").header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt")).andExpect(status().isMethodNotAllowed)
    }

    @Test
    fun `an unknown gym, a flag off gym and a malformed code get the same 404`() {
        val flagOff = seedGym(enabled = false)
        val answers = listOf("nosuchgym", flagOff, "!!").map { code ->
            register(body(code)).andExpect(status().isNotFound)
                .andExpect(jsonPath("$.code").value("REGISTRATION_UNAVAILABLE"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andReturn().response.contentAsString
        }

        assertEquals(1, answers.toSet().size, "the body must not tell the causes apart")
        assertTrue(clerk.created.isEmpty())
    }

    @Test
    fun `invalid input is a 400 whatever the gym, before any lookup`() {
        val code = seedGym()
        val bodies = listOf<(String) -> String>(
            { c -> body(c, password = "short") },
            { c -> body(c, password = "x".repeat(129)) },
            { c -> body(c, username = "a b") },
            { c -> body(c).replace("Ana Silva", "  ") },
        )

        val answers = bodies.map { build ->
            val unknown = register(build("nosuchgym")).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED")).andReturn().response.contentAsString
            val known = register(build(code)).andExpect(status().isBadRequest).andReturn().response.contentAsString
            unknown to known
        }

        answers.forEach { (unknown, known) -> assertEquals(unknown, known) }
        assertTrue(clerk.created.isEmpty())
        assertEquals(0, rowCount(code))
    }

    @Test
    fun `a bad idempotency key or display name is a 400 whatever the gym`() {
        val code = seedGym()
        val cases = listOf<Pair<(String) -> String, String>>(
            { c: String -> body(c) } to "has space",
            { c: String -> body(c) } to "k".repeat(243),
            { c: String -> body(c).replace("Ana Silva", "a".repeat(101)) } to "ok-key",
            { c: String -> body(c).replace("Ana Silva", "Ana\\u0007") } to "ok-key",
        )

        cases.forEach { (build, key) ->
            val unknown = register(build("nosuchgym"), key).andExpect(status().isBadRequest).andReturn().response.contentAsString
            val known = register(build(code), key).andExpect(status().isBadRequest).andReturn().response.contentAsString
            assertEquals(unknown, known)
        }
        assertTrue(clerk.created.isEmpty())
    }

    @Test
    fun `a body that is not JSON is a 415 problem, never a 401`() {
        val code = seedGym()

        mvc.perform(post("/registrations").contentType(MediaType.TEXT_PLAIN).header("Idempotency-Key", "k1").content(body(code)))
            .andExpect(status().isUnsupportedMediaType)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        assertTrue(clerk.created.isEmpty())
    }

    @Test
    fun `path variants of the public route never reach a protected route without a token`() {
        listOf(
            "/registrations;x=1", "/Registrations", "/registrations%2e", "/registrations.json", "/registrations/..;/users",
            "/registrations/../users", "/registrations/", "//users", "/registrations%2fusers",
        ).forEach { path ->
            val outcome = runCatching { mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).header("Idempotency-Key", "k1").content("{}")).andReturn().response.status }
            // Either the firewall refuses the path outright, or the answer is a refusal; never a success or a server error.
            outcome.onSuccess { assertTrue(it in listOf(400, 401, 403, 404, 405), "$path answered $it") }
        }
        assertTrue(clerk.created.isEmpty())
    }

    @Test
    fun `a missing idempotency key or a malformed body is a 400`() {
        val code = seedGym()

        register(body(code), key = null).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        register("""{"gymCode":"$code"}""").andExpect(status().isBadRequest)
        register("not json").andExpect(status().isBadRequest)
        assertTrue(clerk.created.isEmpty())
    }

    @Test
    fun `a Clerk password rejection is 422 PASSWORD_REJECTED and leaves nothing`() {
        val code = seedGym()
        clerk.script += { CreateUserResult.PasswordRejected }

        register(body(code)).andExpect(status().isUnprocessableContent).andExpect(jsonPath("$.code").value("PASSWORD_REJECTED"))

        assertEquals(0, rowCount(code))
    }

    @Test
    fun `a taken username is a 409 USERNAME_TAKEN`() {
        val code = seedGym()
        register(body(code, "ana")).andExpect(status().isCreated)

        register(body(code, "ANA")).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("USERNAME_TAKEN"))

        assertEquals(1, rowCount(code))
    }

    @Test
    fun `the same key replays with 200 and without the password`() {
        val code = seedGym()
        val username = unique("m")
        val key = UUID.randomUUID().toString()
        val first = register(body(code, username), key).andExpect(status().isCreated).andReturn().response.contentAsString

        val replay = register(body(code, username, password = null), key)
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.status").value("AWAITING_APPROVAL"))
            .andReturn().response.contentAsString

        assertEquals(first, replay)
        assertEquals(1, clerk.created.size)
        assertEquals(1, rowCount(code))
    }

    @Test
    fun `the same key with another username is a 409 IDEMPOTENCY_KEY_REUSED`() {
        val code = seedGym()
        val key = UUID.randomUUID().toString()
        register(body(code, "ana"), key).andExpect(status().isCreated)

        register(body(code, "bob", password = null), key).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"))

        assertEquals(1, rowCount(code))
    }

    @Test
    fun `a first request without a password is the uniform 404`() {
        val code = seedGym()

        register(body(code, password = null)).andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("REGISTRATION_UNAVAILABLE"))

        assertEquals(0, rowCount(code))
    }

    @Test
    fun `a gym at its cap answers 409 REGISTRATION_QUEUE_FULL`() {
        val code = seedGym()
        repeat(50) { register(body(code, "user$it")).andExpect(status().isCreated) }

        register(body(code, "late")).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("REGISTRATION_QUEUE_FULL"))

        assertEquals(50, rowCount(code))
    }

    @Test
    fun `a body over 4 KB is refused before it is processed`() {
        val code = seedGym()

        register(body(code, extra = ""","padding":"${"a".repeat(5000)}"""")).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))

        assertTrue(clerk.created.isEmpty())
    }

    @Test
    fun `the password never reaches the logs or any response`(output: CapturedOutput) {
        val secret = "zq-secret-passphrase-4471"
        val code = seedGym()
        val responses = mutableListOf<String>()
        responses += register(body(code, password = secret)).andReturn().response.contentAsString
        clerk.script += { CreateUserResult.PasswordRejected }
        responses += register(body(code, password = secret)).andReturn().response.contentAsString
        responses += register(body(code, "a b", password = secret)).andReturn().response.contentAsString
        responses += register("""{"gymCode":"$code","password":"$secret""").andReturn().response.contentAsString
        responses += register(body(code, password = secret, extra = ""","padding":"${"a".repeat(5000)}"""")).andReturn().response.contentAsString

        assertFalse(responses.any { secret in it })
        assertFalse(secret in output.all, "the password must not be logged")
    }

    @Test
    fun `an Accept the endpoint cannot satisfy is a 406 before anything is registered, not a 500`() {
        val code = seedGym()

        mvc.perform(post("/registrations").contentType(MediaType.APPLICATION_JSON).accept(MediaType.TEXT_PLAIN).header("Idempotency-Key", "k1").content(body(code)))
            .andExpect(status().isNotAcceptable)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, org.hamcrest.Matchers.containsString("no-store")))
        assertTrue(clerk.created.isEmpty())
    }

    @Test
    fun `a gym that vanishes mid-registration gets the uniform unavailable answer`() {
        val response = RegistrationGymProblems().gymNotFound()

        assertEquals(404, response.statusCode.value())
        assertEquals("REGISTRATION_UNAVAILABLE", response.body?.properties?.get("code"))
    }
}
