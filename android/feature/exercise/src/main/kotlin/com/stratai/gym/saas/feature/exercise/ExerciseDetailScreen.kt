package com.stratai.gym.saas.feature.exercise

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.stratai.gym.saas.core.data.ExerciseDetail
import com.stratai.gym.saas.core.data.ExerciseImage
import com.stratai.gym.saas.core.designsystem.Notice
import com.stratai.gym.saas.core.i18n.R
import kotlinx.coroutines.launch

/**
 * One exercise: its step images, then its description. Rendered by the host only while [ExerciseDetailState.open]; back
 * closes it. A retired exercise (the server's 404) shows a notice under the name the caller passed.
 */
@Composable
fun ExerciseDetailScreen(viewModel: ExerciseDetailViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    if (!state.open) return
    BackHandler(onBack = viewModel::close)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(state.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
            TextButton(onClick = viewModel::close) { Text(stringResource(R.string.exercise_detail_back)) }
        }
        when (state.status) {
            ExerciseDetailStatus.LOADING -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            ExerciseDetailStatus.FAILED -> {
                Text(stringResource(R.string.home_error_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.home_error_body))
                Button(onClick = viewModel::retry) { Text(stringResource(R.string.retry)) }
            }
            ExerciseDetailStatus.UNAVAILABLE ->
                Notice(stringResource(R.string.exercise_detail_unavailable_title), stringResource(R.string.exercise_detail_unavailable_body))
            ExerciseDetailStatus.READY -> state.detail?.let { detail ->
                ExerciseBody(detail, state.imagesRefreshed, viewModel::refreshOnce)
            }
        }
    }
}

/** The small "Details" button the lists put next to an exercise; it names the exercise for a screen reader. */
@Composable
fun ExerciseDetailsButton(name: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val description = stringResource(R.string.exercise_detail_open_description, name)
    TextButton(onClick = onClick, modifier = modifier.semantics { contentDescription = description }) { Text(stringResource(R.string.exercise_detail_open)) }
}

/** The first step image as a small decoration next to a name in a list; the name already says what it is. */
@Composable
fun ExerciseThumbnail(image: ExerciseImage, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val request = remember(image.url, image.mediaId) {
        val key = imageCacheKey(image.mediaId)
        ImageRequest.Builder(context).data(image.url).memoryCacheKey(key).diskCacheKey(key).build()
    }
    AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
}

@Composable
private fun ExerciseBody(detail: ExerciseDetail, imagesRefreshed: Boolean, onImageError: () -> Unit) {
    val images = inPositionOrder(detail.images)
    // No images, no carousel: the screen is just the description.
    if (images.isNotEmpty()) ExerciseCarousel(detail.name, images, imagesRefreshed, onImageError)
    detail.description?.let { text ->
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            paragraphsOf(text).forEach { paragraph -> Text(paragraph, style = MaterialTheme.typography.bodyLarge) }
        }
    }
}

/**
 * Swipe or the labelled buttons move between the steps; there is no autoplay. The step label and position sit in a polite
 * live region, so a screen reader announces each change once, and the dots are decoration.
 */
@Composable
private fun ExerciseCarousel(name: String, images: List<ExerciseImage>, imagesRefreshed: Boolean, onImageError: () -> Unit) {
    val total = images.size
    val pager = rememberPagerState { total }
    val scope = rememberCoroutineScope()
    val page = pager.currentPage.coerceIn(0, total - 1)
    val stepLabel = stepLabel(stepKind(page, total))
    val position = stringResource(R.string.exercise_carousel_position, stepLabel, page + 1, total)
    val carouselLabel = stringResource(R.string.exercise_carousel_label, name)
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        HorizontalPager(
            state = pager,
            // The neighbours are loaded ahead, so a swipe lands on a picture that is already there.
            beyondViewportPageCount = 1,
            key = { images[it].mediaId },
            modifier = Modifier.fillMaxWidth().aspectRatio(4f / 3f).semantics {
                contentDescription = carouselLabel
                stateDescription = position
            },
        ) { index ->
            SlideImage(images[index], imageAltText(imageAlt(name, index, total)), imagesRefreshed, onImageError)
        }
        if (total > 1) {
            val previous = stringResource(R.string.exercise_carousel_previous)
            val next = stringResource(R.string.exercise_carousel_next)
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                IconButton(
                    onClick = { scope.launch { pager.animateScrollToPage(page - 1) } },
                    enabled = page > 0,
                    modifier = Modifier.semantics { contentDescription = previous },
                ) { Text("‹", style = MaterialTheme.typography.headlineMedium) }
                Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(position, style = MaterialTheme.typography.labelLarge)
                    Dots(total, page)
                }
                IconButton(
                    onClick = { scope.launch { pager.animateScrollToPage(page + 1) } },
                    enabled = page < total - 1,
                    modifier = Modifier.semantics { contentDescription = next },
                ) { Text("›", style = MaterialTheme.typography.headlineMedium) }
            }
        }
    }
}

/** The page dots. The live text above already says where the member is, so they stay out of the accessibility tree. */
@Composable
private fun Dots(total: Int, current: Int) {
    Row(Modifier.padding(top = 4.dp).clearAndSetSemantics {}, Arrangement.spacedBy(6.dp)) {
        repeat(total) { index ->
            val color = if (index == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
            Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        }
    }
}

/**
 * One step image, cached under a key built from its media id: the signed URL is the data but never the key. When it fails
 * to load the screen is asked once to refresh the links; if the refresh was already spent, a note replaces the image.
 */
@Composable
private fun SlideImage(image: ExerciseImage, alt: String, refreshSpent: Boolean, onError: () -> Unit) {
    // A new URL (after the refresh) is a new chance, so the failure is forgotten with the old link.
    var failed by remember(image.url) { mutableStateOf(false) }
    if (failed) {
        Box(Modifier.fillMaxSize(), Alignment.Center) { Text(stringResource(R.string.exercise_carousel_unavailable), style = MaterialTheme.typography.bodyMedium) }
        return
    }
    val context = LocalContext.current
    val request = remember(image.url, image.mediaId) {
        val key = imageCacheKey(image.mediaId)
        ImageRequest.Builder(context).data(image.url).memoryCacheKey(key).diskCacheKey(key).build()
    }
    AsyncImage(
        model = request,
        contentDescription = alt,
        contentScale = ContentScale.Fit,
        onError = { if (refreshSpent) failed = true else onError() },
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun stepLabel(kind: StepKind): String = stringResource(
    when (kind) {
        StepKind.START -> R.string.exercise_step_start
        StepKind.KEY -> R.string.exercise_step_key
        StepKind.END -> R.string.exercise_step_end
    },
)

@Composable
private fun imageAltText(alt: ImageAlt): String = when (alt) {
    is ImageAlt.Plain -> alt.name
    is ImageAlt.Step -> stringResource(R.string.exercise_carousel_step, alt.name, alt.position, alt.total, stepLabel(alt.kind))
}
