package com.stratai.gym.saas.core.auth

import com.stratai.gym.saas.core.network.session.TokenProvider
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Supplies the Clerk session token to the API client, always off the caller's thread. */
class ClerkTokenProvider @Inject constructor(private val auth: AuthFacade) : TokenProvider {
    override suspend fun token(): String? = withContext(Dispatchers.IO) { auth.token() }
}
