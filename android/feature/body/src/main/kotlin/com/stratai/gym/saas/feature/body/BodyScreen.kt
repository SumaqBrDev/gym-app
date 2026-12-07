package com.stratai.gym.saas.feature.body

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.stratai.gym.saas.core.data.BodyField
import com.stratai.gym.saas.core.data.FieldError
import com.stratai.gym.saas.core.data.Photo
import com.stratai.gym.saas.core.designsystem.Notice
import com.stratai.gym.saas.core.i18n.R
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Measurements, profile photo and progress photos of the member. */
@Composable
fun BodyScreen(viewModel: BodyViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { viewModel.addPhoto(it.toString()) } }
    val pickAvatar = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { viewModel.setAvatar(it.toString()) } }
    val imageOnly = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
    val busy = state.upload != null

    when (state.status) {
        BodyStatus.LOADING -> Box(Modifier.fillMaxWidth().padding(32.dp), Alignment.Center) { CircularProgressIndicator() }
        BodyStatus.FAILED -> Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.home_error_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.home_error_body))
            Button(onClick = viewModel::refresh) { Text(stringResource(R.string.retry)) }
        }
        BodyStatus.READY -> LazyVerticalGrid(
            columns = GridCells.Adaptive(110.dp),
            modifier = Modifier.fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (state.readOnly) Notice(stringResource(R.string.membership_expired_title), stringResource(R.string.membership_expired_body))
                    state.message?.let { Message(it, viewModel::dismissMessage) }
                    Avatar(state, busy, onChange = { pickAvatar.launch(imageOnly) }, onImageError = viewModel::onImageError)
                    BodyForm(state, viewModel)
                    Text(stringResource(R.string.body_photos_title), style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = state.photoWeight,
                        onValueChange = viewModel::onPhotoWeight,
                        label = { Text(stringResource(R.string.body_photo_weight)) },
                        isError = state.photoWeightError != null,
                        supportingText = state.photoWeightError?.let { { Text(it.text(BodyField.CURRENT_WEIGHT)) } },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(onClick = { pickPhoto.launch(imageOnly) }, enabled = !busy) { Text(stringResource(R.string.body_photo_add)) }
                    state.upload?.let { UploadStatus(it) }
                    if (state.photos.isEmpty()) Text(stringResource(R.string.body_photos_empty))
                }
            }
            items(state.photos, key = { it.id }) { photo -> PhotoCell(photo, onError = viewModel::onImageError, onDelete = { viewModel.askDelete(photo.id) }) }
            if (state.photosTruncated) item(span = { GridItemSpan(maxLineSpan) }) { Text(stringResource(R.string.body_photos_truncated)) }
        }
    }

    state.pendingDelete?.let {
        AlertDialog(
            onDismissRequest = viewModel::cancelDelete,
            title = { Text(stringResource(R.string.body_photo_delete_title)) },
            text = { Text(stringResource(R.string.body_photo_delete_body)) },
            confirmButton = { TextButton(onClick = viewModel::confirmDelete) { Text(stringResource(R.string.body_photo_delete)) } },
            dismissButton = { TextButton(onClick = viewModel::cancelDelete) { Text(stringResource(R.string.body_cancel)) } },
        )
    }
}

@Composable
private fun BodyForm(state: BodyUiState, viewModel: BodyViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            Triple(BodyField.HEIGHT, R.string.body_height, state.input.height),
            Triple(BodyField.START_WEIGHT, R.string.body_start_weight, state.input.start),
            Triple(BodyField.CURRENT_WEIGHT, R.string.body_current_weight, state.input.current),
            Triple(BodyField.TARGET_WEIGHT, R.string.body_target_weight, state.input.target),
        ).forEach { (field, label, value) ->
            val error = state.errors[field]
            OutlinedTextField(
                value = value,
                onValueChange = { viewModel.onInput(field, it) },
                label = { Text(stringResource(label)) },
                isError = error != null,
                supportingText = error?.let { { Text(it.text(field)) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Button(onClick = viewModel::save, enabled = !state.saving) { Text(stringResource(R.string.body_save)) }
    }
}

@Composable
private fun FieldError.text(field: BodyField): String = when (this) {
    FieldError.INVALID -> stringResource(R.string.body_error_invalid)
    FieldError.TOO_MANY_DECIMALS -> stringResource(R.string.body_error_decimals)
    FieldError.OUT_OF_RANGE -> stringResource(if (field == BodyField.HEIGHT) R.string.body_error_height_range else R.string.body_error_weight_range)
}

@Composable
private fun Message(message: BodyMessage, onDismiss: () -> Unit) {
    val text = when (message) {
        BodyMessage.SAVED -> R.string.body_message_saved
        BodyMessage.MEMBERSHIP_EXPIRED -> R.string.body_message_membership
        BodyMessage.NETWORK -> R.string.body_message_network
        BodyMessage.SERVER -> R.string.body_message_server
        BodyMessage.TOO_MANY_UPLOADS -> R.string.body_message_too_many_uploads
        BodyMessage.PHOTO_TOO_LARGE -> R.string.body_message_photo_too_large
        BodyMessage.PHOTO_UNREADABLE -> R.string.body_message_photo_unreadable
        BodyMessage.PHOTO_UNPROCESSABLE -> R.string.body_message_photo_unprocessable
        BodyMessage.FILE_REJECTED -> R.string.body_message_file_rejected
        BodyMessage.UPLOAD_EXPIRED -> R.string.body_message_upload_expired
        BodyMessage.UPLOAD_INCOMPLETE -> R.string.body_message_upload_incomplete
        BodyMessage.FAILED -> R.string.body_message_failed
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(stringResource(text), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.body_message_dismiss)) }
    }
}

@Composable
private fun UploadStatus(upload: UploadState) {
    when (upload.stage) {
        UploadStage.PREPARING -> Text(stringResource(R.string.body_preparing))
        UploadStage.SAVING -> Text(stringResource(R.string.body_finishing))
        UploadStage.UPLOADING -> {
            Text(stringResource(R.string.body_uploading, (upload.progress * 100).toInt()))
            LinearProgressIndicator(progress = { upload.progress }, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Avatar(state: BodyUiState, busy: Boolean, onChange: () -> Unit, onImageError: (String) -> Unit) {
    val mediaId = state.saved?.avatarMediaId
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        if (mediaId != null) {
            CachedImage(
                url = state.saved?.avatarUrl,
                cacheKey = "avatar:$mediaId",
                description = stringResource(R.string.body_avatar_description),
                onError = { onImageError(mediaId) },
                modifier = Modifier.size(72.dp).clip(CircleShape),
            )
        }
        OutlinedButton(onClick = onChange, enabled = !busy) { Text(stringResource(R.string.body_avatar_change)) }
    }
}

@Composable
private fun PhotoCell(photo: Photo, onError: (String) -> Unit, onDelete: () -> Unit) {
    val date = remember(photo.takenAt) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(photo.takenAt.atZone(ZoneId.systemDefault())) }
    Column {
        CachedImage(
            url = photo.url,
            cacheKey = "photo:${photo.mediaId}",
            description = stringResource(R.string.body_photo_description, date),
            onError = { onError(photo.mediaId) },
            modifier = Modifier.fillMaxWidth().aspectRatio(1f),
        )
        Text(date, style = MaterialTheme.typography.labelSmall)
        TextButton(onClick = onDelete) { Text(stringResource(R.string.body_photo_delete)) }
    }
}

/**
 * The picture is cached in memory only (never on disk, it is private) under [cacheKey], which is built from the media id: the signed URL changes on every load and
 * must never be the key. A load error asks the view model for fresh URLs, once. Nothing here logs the URL.
 */
@Composable
private fun CachedImage(url: String?, cacheKey: String, description: String, onError: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val request = remember(url, cacheKey) {
        ImageRequest.Builder(context)
            .data(url)
            .memoryCacheKey(cacheKey)
            // Private pictures live in memory only: nothing of them is written to the unencrypted disk cache.
            .diskCachePolicy(CachePolicy.DISABLED)
            .crossfade(true)
            .build()
    }
    AsyncImage(model = request, contentDescription = description, contentScale = ContentScale.Crop, onError = { onError() }, modifier = modifier)
}
