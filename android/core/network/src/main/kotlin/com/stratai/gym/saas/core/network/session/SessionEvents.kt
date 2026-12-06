package com.stratai.gym.saas.core.network.session

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide session signals. [events] is not replayed: use it for one-shot reactions. [state] keeps the last
 * blocking state, so a response that arrives before the UI subscribes (a 403 on the first request) is not lost.
 * Publishing never suspends, so it is safe from an OkHttp interceptor thread.
 */
@Singleton
class SessionEvents @Inject constructor() {
    private val shared = MutableSharedFlow<SessionEvent>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val current = MutableStateFlow<SessionState>(SessionState.Active)

    val events: SharedFlow<SessionEvent> = shared.asSharedFlow()

    val state: StateFlow<SessionState> = current.asStateFlow()

    fun publish(event: SessionEvent) {
        when (event) {
            SessionEvent.Unauthenticated -> current.value = SessionState.Unauthenticated
            is SessionEvent.Blocked -> current.value = SessionState.Blocked(event.reason)
            SessionEvent.PasswordChangeRequired -> current.value = SessionState.PasswordChangeRequired
            SessionEvent.MembershipExpired -> Unit
        }
        shared.tryEmit(event)
    }

    /** Clears the blocking state, e.g. after the user signs in again. */
    fun reset() {
        current.value = SessionState.Active
    }
}
