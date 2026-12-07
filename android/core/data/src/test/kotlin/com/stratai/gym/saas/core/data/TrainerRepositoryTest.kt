package com.stratai.gym.saas.core.data

import com.stratai.gym.saas.core.network.di.NetworkModule
import com.stratai.gym.saas.core.network.session.SessionEvents
import com.stratai.gym.saas.core.network.session.TokenProvider
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** Runs the trainer's member list through the real generated client against a fake server. */
class TrainerRepositoryTest {
    private val server = MockWebServer()

    @Before
    fun start() = server.start()

    @After
    fun stop() = server.close()

    private fun repository(): TrainerRepository {
        val client = NetworkModule.okHttpClient(TokenProvider { "tok" }, SessionEvents())
        val api = NetworkModule.apiClient(server.url("/").toString(), client)
        return RetrofitTrainerRepository(NetworkModule.trainingApi(api))
    }

    private fun json(code: Int, body: String) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    @Test
    fun `members are listed with the monthly progress asked for and mapped by state`() = runTest {
        server.enqueue(
            json(
                200,
                """{"items":[
                {"memberId":"3f2b8c1e-0000-4000-8000-000000000001","username":"ana","displayName":"Ana",
                 "monthlyProgress":{"period":{"kind":"MONTH","from":"2026-12-01","to":"2026-12-31"},"programId":"3f2b8c1e-0000-4000-8000-0000000000a1","state":"OK",
                 "planned":12,"executed":9,"percent":75,"plannedDays":4,"attendedDays":3}},
                {"memberId":"3f2b8c1e-0000-4000-8000-000000000002","username":"bob","displayName":"Bob",
                 "monthlyProgress":{"period":{"kind":"MONTH","from":"2026-12-01","to":"2026-12-31"},"programId":null,"state":"NO_PROGRAM","planned":0,"executed":0,"percent":null,"plannedDays":0,"attendedDays":0}},
                {"memberId":"3f2b8c1e-0000-4000-8000-000000000003","username":"cy","displayName":"Cy","monthlyProgress":null}]}""",
            ),
        )

        val members = (repository().members() as DataResult.Success).value

        val request = server.takeRequest()
        assertEquals("/trainer/members", request.url.encodedPath)
        assertEquals("monthlyProgress", request.url.queryParameter("include"))
        assertEquals(listOf("Ana", "Bob", "Cy"), members.map { it.displayName })
        assertEquals("3f2b8c1e-0000-4000-8000-000000000001", members[0].memberId)
        assertEquals(75, members[0].monthly!!.percent)
        assertEquals(ProgressState.OK, members[0].monthly!!.state)
        assertEquals(ProgressState.NO_PROGRAM, members[1].monthly!!.state)
        assertNull(members[1].monthly!!.percent)
        assertNull(members[2].monthly)
    }

    @Test
    fun `an empty list is a success`() = runTest {
        server.enqueue(json(200, """{"items":[]}"""))

        assertEquals(emptyList<TrainerMember>(), (repository().members() as DataResult.Success).value)
    }

    @Test
    fun `failures are classified`() = runTest {
        server.enqueue(json(500, "{}"))
        assertEquals(DataResult.Failure(FailureReason.SERVER), repository().members())

        server.enqueue(json(403, "{}"))
        assertEquals(DataResult.Failure(FailureReason.OTHER), repository().members())

        server.enqueue(json(200, "not json"))
        assertEquals(DataResult.Failure(FailureReason.NETWORK), repository().members())
    }
}
