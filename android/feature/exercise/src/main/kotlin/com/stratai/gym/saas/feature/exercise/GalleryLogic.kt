package com.stratai.gym.saas.feature.exercise

import com.stratai.gym.saas.core.data.ExerciseImage

/** What a step of the gallery shows: where the movement starts, its key moment, and where it ends. */
enum class StepKind { START, KEY, END }

/** The kind of the image at [index] (0-based) in a gallery of [total]: two images are start and end. */
fun stepKind(index: Int, total: Int): StepKind = when {
    index <= 0 -> StepKind.START
    index >= total - 1 -> StepKind.END
    else -> StepKind.KEY
}

/** What describes an image to a screen reader; the screen turns it into a localized sentence. */
sealed interface ImageAlt {
    /** A lone image needs no step: the exercise name says it all. */
    data class Plain(val name: String) : ImageAlt

    /** One image of a series: [position] is 1-based. */
    data class Step(val name: String, val position: Int, val total: Int, val kind: StepKind) : ImageAlt
}

fun imageAlt(name: String, index: Int, total: Int): ImageAlt =
    if (total <= 1) ImageAlt.Plain(name) else ImageAlt.Step(name, index + 1, total, stepKind(index, total))

/**
 * The cache key of an image: built from its media id because the signed URL changes on every load and must never be the
 * key, or every refresh would miss the cache.
 */
fun imageCacheKey(mediaId: String): String = "exercise-image:$mediaId"

/** The gallery in position order; the server's order is not trusted. */
fun inPositionOrder(images: List<ExerciseImage>): List<ExerciseImage> = images.sortedBy { it.position }

/**
 * Whether the slide shows its "could not be loaded" note: the image errored on the link it has now and the one refresh of
 * the links is spent (it was used, or it is in flight). A refresh that brings a different link is a new chance.
 */
fun isUnavailable(erroredUrl: String?, url: String, refreshSpent: Boolean): Boolean = refreshSpent && erroredUrl == url

/** Splits a description into its paragraphs: blocks separated by blank lines (CRLF tolerated), empty ones dropped. */
fun paragraphsOf(text: String): List<String> =
    text.replace("\r\n", "\n").split(Regex("""\n\s*\n""")).map { it.trim() }.filter { it.isNotEmpty() }
