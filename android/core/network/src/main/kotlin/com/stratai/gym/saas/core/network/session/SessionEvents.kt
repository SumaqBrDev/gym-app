package com.stratai.gym.saas.core.network.session

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Process-wide stream of [SessionEvent]s. Events are not replayed: the app collects it from a process-scoped
 * coroutine and keeps its own state. Publishing never suspends, so it is safe from an OkHttp interceptor thread.
 */
@Singleton
class SessionEvents @Inject constructor() {
    private val shared = MutableSharedFlow<SessionEvent>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val events: SharedFlow<SessionEvent> = shared.asSharedFlow()

    fun publish(event: SessionEvent) {
        shared.tryEmit(event)
    }
}
