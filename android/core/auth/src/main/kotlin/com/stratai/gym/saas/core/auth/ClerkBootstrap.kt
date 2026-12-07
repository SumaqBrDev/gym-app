package com.stratai.gym.saas.core.auth

import android.content.Context
import com.clerk.api.Clerk

/** Keeps the SDK entry point inside `:core:auth` so no other module depends on Clerk. */
object ClerkBootstrap {
    fun initialize(context: Context, publishableKey: String) {
        Clerk.initialize(context.applicationContext, publishableKey)
    }
}
