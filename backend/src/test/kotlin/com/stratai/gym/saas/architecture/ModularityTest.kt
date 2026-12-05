package com.stratai.gym.saas.architecture

import com.stratai.gym.saas.BackendApplication
import org.junit.jupiter.api.Test
import org.springframework.modulith.core.ApplicationModules

class ModularityTest {
    @Test
    fun `module structure has no cycles and respects named interfaces`() {
        ApplicationModules.of(BackendApplication::class.java).verify()
    }
}
