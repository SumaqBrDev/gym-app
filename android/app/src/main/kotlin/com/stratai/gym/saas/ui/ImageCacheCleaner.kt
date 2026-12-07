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
 * Clears Coil's memory cache right away and its disk cache off the main thread. Private pictures are never written
 * to disk (their requests disable it), so the disk clear is belt and braces; it also drops the cached gym logo,
 * which is fetched again.
 */
class CoilImageCacheCleaner(private val context: Context) : ImageCacheCleaner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun clear() {
        val loader = SingletonImageLoader.get(context)
        loader.memoryCache?.clear()
        scope.launch { loader.diskCache?.clear() }
    }
}
