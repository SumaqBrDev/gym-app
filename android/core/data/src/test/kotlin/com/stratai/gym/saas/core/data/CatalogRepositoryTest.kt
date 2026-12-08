package com.stratai.gym.saas.core.data

import com.stratai.gym.saas.core.network.di.NetworkModule
import com.stratai.gym.saas.core.network.session.SessionEvents
import com.stratai.gym.saas.core.network.session.TokenProvider
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Runs the repository through the real generated client against a fake server. */
class CatalogRepositoryTest {
    private val server = MockWebServer()
    private val exerciseId = "3f2b8c1e-0000-4000-8000-0000000000e1"
    private val first = "3f2b8c1e-0000-4000-8000-0000000000a1"
    private val second = "3f2b8c1e-0000-4000-8000-0000000000a2"

    @Before
    fun start() = server.start()

    @After
    fun stop() = server.close()

    private fun repository(): CatalogRepository {
        val client = NetworkModule.okHttpClient(TokenProvider { "tok" }, SessionEvents())
        val api = NetworkModule.apiClient(server.url("/").toString(), client)
        return RetrofitCatalogRepository(NetworkModule.catalogApi(api))
    }

    private fun json(code: Int, body: String) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    private fun exerciseJson(images: String, description: String? = "\"Step one.\n\nStep two.\"") =
        """{"id":"$exerciseId","scope":"GLOBAL","name":"Bench press","description":$description,"muscleGroup":"chest","equipment":"barbell","images":[$images]}"""

    @Test
    fun `the detail carries the name, the description and the images in position order`() = runTest {
        val images = """{"position":2,"mediaId":"$second","url":"https://cdn.example/two?sig=b"},{"position":1,"mediaId":"$first","url":"https://cdn.example/one?sig=a"}"""
        server.enqueue(json(200, exerciseJson(images)))

        val detail = (repository().exercise(exerciseId) as DataResult.Success).value

        assertEquals("/exercises/$exerciseId", server.takeRequest().url.encodedPath)
        assertEquals(exerciseId, detail.id)
        assertEquals("Bench press", detail.name)
        assertEquals("Step one.\n\nStep two.", detail.description)
        assertEquals(listOf(1, 2), detail.images.map { it.position })
        assertEquals(listOf(first, second), detail.images.map { it.mediaId })
        assertEquals("https://cdn.example/one?sig=a", detail.images.first().url)
    }

    @Test
    fun `an exercise without images or description has an empty gallery and no description`() = runTest {
        server.enqueue(json(200, exerciseJson("", description = "null")))

        val detail = (repository().exercise(exerciseId) as DataResult.Success).value

        assertTrue(detail.images.isEmpty())
        assertEquals(null, detail.description)
    }

    @Test
    fun `a retired or foreign exercise is not found`() = runTest {
        server.enqueue(
            MockResponse.Builder().code(404).addHeader("Content-Type", "application/problem+json")
                .body("""{"type":"about:blank","title":"x","status":404,"code":"NOT_FOUND"}""").build(),
        )

        assertEquals(DataResult.Failure(FailureReason.NOT_FOUND), repository().exercise(exerciseId))
    }

    @Test
    fun `an id that is not a uuid is not found and never reaches the server`() = runTest {
        assertEquals(DataResult.Failure(FailureReason.NOT_FOUND), repository().exercise("not-a-uuid"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `the signed url never shows up in a printed image or detail`() {
        val image = ExerciseImage(1, first, "https://cdn.example/one?sig=secret")
        val detail = ExerciseDetail(exerciseId, "Bench press", null, listOf(image))

        assertFalse(image.toString().contains("secret"))
        assertFalse(detail.toString().contains("secret"))
        assertTrue(image.toString().contains(first))
    }

    @Test
    fun `a server error and an unreachable server are told apart from not found`() = runTest {
        server.enqueue(json(503, "{}"))
        assertEquals(DataResult.Failure(FailureReason.SERVER), repository().exercise(exerciseId))


        val repository = repository()
        server.close()
        assertEquals(DataResult.Failure(FailureReason.NETWORK), repository.exercise(exerciseId))
    }
}
