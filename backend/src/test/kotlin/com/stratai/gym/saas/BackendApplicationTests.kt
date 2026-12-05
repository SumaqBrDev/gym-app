package com.stratai.gym.saas

import java.time.Clock
import kotlin.test.assertNotNull
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import

@Import(TestcontainersConfiguration::class)
@SpringBootTest
class BackendApplicationTests @Autowired constructor(private val clock: Clock) {

    @Test
    fun `context loads against a real Postgres and exposes the shared clock`() {
        assertNotNull(clock)
    }
}
