package com.stratai.gym.saas.ui

import com.stratai.gym.saas.core.auth.Profile

/**
 * Image cache key for the gym logo. The logo URL is signed and changes on every `/me` call, so the key comes from the
 * media id: the same logo is reused across calls and a replaced logo (new media id) is fetched again.
 */
fun logoCacheKey(profile: Profile): String? = profile.logoMediaId?.let { "gym-logo:$it" }
