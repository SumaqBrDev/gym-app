package com.stratai.gym.saas.ui

import android.content.Context
import coil3.SingletonImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Empties the image caches, so a member's private pictures do not outlive their session. */
fun interface ImageCacheCleaner {
    fun clear()
}

/**
 * Clears Coil's memory cache right away and its disk cache off the main thread, which is fire-and-forget. That is enough
 * because private pictures (body photos, avatars, exercise images, which may belong to a gym) are requested with the disk
 * cache disabled and so never reach the disk; the disk clear only drops what is not private, such as the gym logo, which is
 * fetched again.
 */
class CoilImageCacheCleaner(private val context: Context) : ImageCacheCleaner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun clear() {
        val loader = SingletonImageLoader.get(context)
        loader.memoryCache?.clear()
        scope.launch { loader.diskCache?.clear() }
    }
}
