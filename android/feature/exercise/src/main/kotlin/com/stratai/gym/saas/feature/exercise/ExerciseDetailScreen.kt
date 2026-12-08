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
import androidx.compose.material3.Surface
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.stratai.gym.saas.core.data.ExerciseDetail
import com.stratai.gym.saas.core.data.ExerciseImage
import com.stratai.gym.saas.core.designsystem.Notice
import com.stratai.gym.saas.core.i18n.R
import kotlinx.coroutines.launch

/**
 * Draws the exercise detail over [content] while it is open. The content stays composed underneath (so its scroll, expanded
 * cards and loaded data survive), but it is taken out of the accessibility tree and cannot be touched. Back closes the
 * detail: its BackHandler is composed after the content's, so it wins.
 */
@Composable
fun WithExerciseDetail(viewModel: ExerciseDetailViewModel = viewModel(), content: @Composable () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().then(if (state.open) Modifier.clearAndSetSemantics {} else Modifier)) { content() }
        if (state.open) {
            // Opaque and pointer-consuming: nothing underneath shows through or receives a tap.
            Surface(Modifier.fillMaxSize().pointerInput(Unit) {}, color = MaterialTheme.colorScheme.background) { ExerciseDetailScreen(viewModel) }
        }
    }
}

/** One exercise: its step images, then its description. A retired exercise (the server's 404) shows a notice under the name the caller passed. */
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
            ExerciseDetailStatus.LOADING -> {
                val loading = stringResource(R.string.loading)
                CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).semantics { contentDescription = loading })
            }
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
    val request = remember(image.url, image.mediaId) { exerciseImageRequest(context, image) }
    AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
}

@Composable
private fun ExerciseBody(detail: ExerciseDetail, imagesRefreshed: Boolean, onImageError: () -> Unit) {
    val images = remember(detail.images) { inPositionOrder(detail.images) }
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
            modifier = Modifier.fillMaxWidth().aspectRatio(4f / 3f).semantics { contentDescription = carouselLabel },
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
                ) { Text("‹", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.clearAndSetSemantics {}) }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    // The one announcement of a page change: a polite live region on the text itself.
                    Text(position, style = MaterialTheme.typography.labelLarge, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    Dots(total, page)
                }
                IconButton(
                    onClick = { scope.launch { pager.animateScrollToPage(page + 1) } },
                    enabled = page < total - 1,
                    modifier = Modifier.semantics { contentDescription = next },
                ) { Text("›", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.clearAndSetSemantics {}) }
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
    // The link that errored; a new link (after the refresh) differs from it and gets a fresh try.
    var erroredUrl by remember { mutableStateOf<String?>(null) }
    if (isUnavailable(erroredUrl, image.url, refreshSpent)) {
        Box(Modifier.fillMaxSize(), Alignment.Center) { Text(stringResource(R.string.exercise_carousel_unavailable), style = MaterialTheme.typography.bodyMedium) }
        return
    }
    val context = LocalContext.current
    val request = remember(image.url, image.mediaId) { exerciseImageRequest(context, image) }
    AsyncImage(
        model = request,
        contentDescription = alt,
        contentScale = ContentScale.Fit,
        onError = {
            erroredUrl = image.url
            // The first error spends the one refresh; the note shows at once and goes away if fresh links arrive.
            if (!refreshSpent) onError()
        },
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
