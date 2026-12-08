package com.stratai.gym.saas.feature.exercise

import android.content.Context
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.stratai.gym.saas.core.data.ExerciseImage

/**
 * The request for one exercise image. Custom exercises belong to a gym, so nothing is written to the unencrypted disk
 * cache (the same rule as the body photos); the memory cache keeps it under a key built from the media id, never the
 * signed URL, which changes on every load.
 */
fun exerciseImageRequest(context: Context, image: ExerciseImage): ImageRequest =
    ImageRequest.Builder(context)
        .data(image.url)
        .memoryCacheKey(imageCacheKey(image.mediaId))
        .diskCachePolicy(CachePolicy.DISABLED)
        .build()
