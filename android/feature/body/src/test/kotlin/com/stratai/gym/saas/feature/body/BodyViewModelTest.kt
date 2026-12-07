package com.stratai.gym.saas.feature.body

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.lifecycle.viewmodel.initializer
import com.stratai.gym.saas.core.data.BodyChanges
import com.stratai.gym.saas.core.data.BodyData
import com.stratai.gym.saas.core.data.BodyField
import com.stratai.gym.saas.core.data.DataResult
import com.stratai.gym.saas.core.data.FailureReason
import com.stratai.gym.saas.core.data.FakeBodyRepository
import com.stratai.gym.saas.core.data.FakeMediaUploader
import com.stratai.gym.saas.core.data.FakePhotoPreparer
import com.stratai.gym.saas.core.data.FieldError
import com.stratai.gym.saas.core.data.MainDispatcherRule
import com.stratai.gym.saas.core.data.MembershipStatus
import com.stratai.gym.saas.core.data.Photo
import com.stratai.gym.saas.core.data.PhotoList
import com.stratai.gym.saas.core.data.PreparedImage
import com.stratai.gym.saas.core.data.PrepareResult
import com.stratai.gym.saas.core.data.UploadPurpose
import java.io.File
import java.math.BigDecimal
import java.nio.file.Files
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BodyViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val repository = FakeBodyRepository()
    private val preparer = FakePhotoPreparer()
    private val uploader = FakeMediaUploader()
    private val membership = MembershipStatus()
    private val member = "m-1"

    private val saved = BodyData(BigDecimal("175.50"), BigDecimal("82"), null, BigDecimal("75"), null, null)

    private fun photo(id: String, url: String? = "https://cdn.test/$id?sig=1") = Photo(id, "media-$id", Instant.parse("2026-12-05T10:00:00Z"), null, url)

    private fun viewModel(id: String? = member) = BodyViewModel(repository, uploader, preparer, { id }, membership)

    private fun loaded(): BodyViewModel {
        repository.body = DataResult.Success(saved)
        repository.photos = DataResult.Success(PhotoList(listOf(photo("p1"), photo("p2")), false))
        return viewModel()
    }

    private fun tempImage(): PreparedImage {
        val file = Files.createTempFile("body-test", ".jpg").toFile().also { it.writeBytes(ByteArray(10)) }
        return PreparedImage(file, 10)
    }

    @Test
    fun `loads the measurements into the form and the photos newest first`() {
        val vm = loaded()
        val state = vm.state.value
        assertEquals(BodyStatus.READY, state.status)
        assertEquals("175.5", state.input.height)
        assertEquals("82", state.input.start)
        assertEquals("", state.input.current)
        assertEquals(listOf("p1", "p2"), state.photos.map { it.id })
    }

    @Test
    fun `a failed first load can be retried`() {
        repository.body = DataResult.Failure(FailureReason.NETWORK)
        val vm = viewModel()
        assertEquals(BodyStatus.FAILED, vm.state.value.status)
        repository.body = DataResult.Success(saved)
        vm.refresh()
        assertEquals(BodyStatus.READY, vm.state.value.status)
    }

    @Test
    fun `saving sends only the fields that changed and shows the saved record`() {
        val vm = loaded()
        repository.update = DataResult.Success(saved.copy(currentWeightKg = BigDecimal("79.5")))
        vm.onInput(BodyField.CURRENT_WEIGHT, "79,5")
        vm.save()
        assertEquals(listOf(BodyChanges(currentWeightKg = BigDecimal("79.5"))), repository.updates)
        assertEquals("79.5", vm.state.value.input.current)
        assertEquals(BodyMessage.SAVED, vm.state.value.message)
        assertFalse(vm.state.value.saving)
    }

    @Test
    fun `invalid input blocks the call and editing a field clears its error`() {
        val vm = loaded()
        vm.onInput(BodyField.HEIGHT, "300")
        vm.save()
        assertTrue(repository.updates.isEmpty())
        assertEquals(FieldError.OUT_OF_RANGE, vm.state.value.errors[BodyField.HEIGHT])
        vm.onInput(BodyField.HEIGHT, "180")
        assertNull(vm.state.value.errors[BodyField.HEIGHT])
    }

    @Test
    fun `saving with nothing changed makes no call`() {
        val vm = loaded()
        vm.save()
        assertTrue(repository.updates.isEmpty())
    }

    @Test
    fun `a refused save keeps what was typed and says why`() {
        val vm = loaded()
        repository.update = DataResult.Failure(FailureReason.MEMBERSHIP_EXPIRED)
        vm.onInput(BodyField.CURRENT_WEIGHT, "79")
        vm.save()
        assertEquals("79", vm.state.value.input.current)
        assertEquals(BodyMessage.MEMBERSHIP_EXPIRED, vm.state.value.message)
    }

    @Test
    fun `the banner follows the membership flag`() {
        val vm = loaded()
        membership.markExpired(member)
        assertTrue(vm.state.value.readOnly)
        membership.markActive(member)
        assertFalse(vm.state.value.readOnly)
    }

    @Test
    fun `adding a photo prepares, uploads, registers it with the weight and reloads the list`() {
        val vm = loaded()
        val image = tempImage()
        preparer.result = PrepareResult.Ready(image)
        repository.add = DataResult.Success(photo("p3"))
        vm.onPhotoWeight("71,2")
        vm.addPhoto("content://picked/1")
        assertEquals(listOf("content://picked/1" to UploadPurpose.PROGRESS_PHOTO), preparer.prepared)
        assertEquals(listOf(UploadPurpose.PROGRESS_PHOTO), uploader.uploads)
        assertEquals(listOf("media-1" to BigDecimal("71.2")), repository.added)
        assertEquals(2, repository.photoCalls)
        assertEquals("", vm.state.value.photoWeight)
        assertNull(vm.state.value.upload)
    }

    @Test
    fun `progress is visible while the bytes go out and gone when done`() {
        val vm = loaded()
        preparer.result = PrepareResult.Ready(tempImage())
        repository.add = DataResult.Success(photo("p3"))
        uploader.progress = listOf(0.5f)
        uploader.gate = CompletableDeferred()
        vm.addPhoto("content://picked/1")
        assertEquals(UploadState(UploadStage.UPLOADING, 0.5f), vm.state.value.upload)
        uploader.gate!!.complete(Unit)
        assertNull(vm.state.value.upload)
    }

    @Test
    fun `a bad optional weight stops before any picture is touched`() {
        val vm = loaded()
        vm.onPhotoWeight("1000")
        vm.addPhoto("content://picked/1")
        assertTrue(preparer.prepared.isEmpty())
        assertEquals(FieldError.OUT_OF_RANGE, vm.state.value.photoWeightError)
    }

    @Test
    fun `a picture that cannot be prepared or is too large says so and uploads nothing`() {
        val vm = loaded()
        preparer.result = PrepareResult.TooLarge
        vm.addPhoto("content://picked/1")
        assertEquals(BodyMessage.PHOTO_TOO_LARGE, vm.state.value.message)
        preparer.result = PrepareResult.Unreadable
        vm.addPhoto("content://picked/2")
        assertEquals(BodyMessage.PHOTO_UNREADABLE, vm.state.value.message)
        assertTrue(uploader.uploads.isEmpty())
    }

    @Test
    fun `too many pending uploads and a failed upload have their own messages and the temp file goes away`() {
        val vm = loaded()
        val image = tempImage()
        preparer.result = PrepareResult.Ready(image)
        uploader.result = DataResult.Failure(FailureReason.TOO_MANY_PENDING_UPLOADS)
        vm.addPhoto("content://picked/1")
        assertEquals(BodyMessage.TOO_MANY_UPLOADS, vm.state.value.message)
        assertFalse(image.file.exists())
        val second = tempImage()
        preparer.result = PrepareResult.Ready(second)
        uploader.result = DataResult.Failure(FailureReason.NETWORK)
        vm.addPhoto("content://picked/2")
        assertEquals(BodyMessage.NETWORK, vm.state.value.message)
        assertTrue(repository.added.isEmpty())
        assertFalse(second.file.exists())
    }

    @Test
    fun `a second picture is ignored while one is on its way`() {
        val vm = loaded()
        preparer.result = PrepareResult.Ready(tempImage())
        repository.add = DataResult.Success(photo("p3"))
        uploader.gate = CompletableDeferred()
        vm.addPhoto("content://picked/1")
        vm.addPhoto("content://picked/2")
        assertEquals(1, preparer.prepared.size)
        uploader.gate!!.complete(Unit)
    }

    @Test
    fun `the avatar goes through the same upload with its own purpose and replaces the shown one`() {
        val vm = loaded()
        preparer.result = PrepareResult.Ready(tempImage())
        repository.avatar = DataResult.Success(saved.copy(avatarMediaId = "media-1", avatarUrl = "https://cdn.test/a?sig=2"))
        vm.setAvatar("content://picked/9")
        assertEquals(listOf(UploadPurpose.AVATAR), uploader.uploads)
        assertEquals(listOf("media-1"), repository.avatars)
        assertEquals("media-1", vm.state.value.saved?.avatarMediaId)
    }

    @Test
    fun `deleting needs a confirmation and cancelling does nothing`() {
        val vm = loaded()
        vm.askDelete("p1")
        assertEquals("p1", vm.state.value.pendingDelete?.id)
        assertTrue(repository.deleted.isEmpty())
        vm.cancelDelete()
        assertNull(vm.state.value.pendingDelete)
        vm.askDelete("p1")
        vm.confirmDelete()
        assertEquals(listOf("p1"), repository.deleted)
        assertEquals(listOf("p2"), vm.state.value.photos.map { it.id })
        assertNull(vm.state.value.pendingDelete)
    }

    @Test
    fun `a failed delete keeps the photo`() {
        val vm = loaded()
        repository.delete = DataResult.Failure(FailureReason.NETWORK)
        vm.askDelete("p1")
        vm.confirmDelete()
        assertEquals(listOf("p1", "p2"), vm.state.value.photos.map { it.id })
        assertEquals(BodyMessage.NETWORK, vm.state.value.message)
    }

    @Test
    fun `an image that fails to load refreshes the signed urls once per picture`() {
        val vm = loaded()
        val before = repository.photoCalls
        vm.onImageError("media-p1")
        vm.onImageError("media-p1")
        assertEquals(before + 1, repository.photoCalls)
        vm.onImageError("media-p2")
        assertEquals(before + 2, repository.photoCalls)
    }

    @Test
    fun `clearing the member scope cancels the upload and deletes the temp file`() {
        val image = tempImage()
        preparer.result = PrepareResult.Ready(image)
        uploader.gate = CompletableDeferred()
        repository.body = DataResult.Success(saved)
        val store = ViewModelStore()
        val vm = ViewModelProvider.create(store, viewModelFactory { initializer { viewModel() } })[BodyViewModel::class.java]
        vm.addPhoto("content://picked/1")
        assertEquals(UploadStage.UPLOADING, vm.state.value.upload?.stage)
        store.clear()
        assertFalse(File(image.file.path).exists())
        assertTrue(repository.added.isEmpty())
    }

    @Test
    fun `a url that expires again after a refresh is refreshed again`() {
        val vm = loaded()
        vm.onImageError("media-p1")
        val afterFirst = repository.photoCalls
        vm.onImageError("media-p1")
        assertEquals(afterFirst, repository.photoCalls)

        vm.refresh()
        val afterRefresh = repository.photoCalls
        vm.onImageError("media-p1")

        assertEquals(afterRefresh + 1, repository.photoCalls)
    }

    @Test
    fun `a picture too big to process has its own message and uploads nothing`() {
        val vm = loaded()
        preparer.result = PrepareResult.TooLargeToProcess
        vm.addPhoto("content://picked/1")
        assertEquals(BodyMessage.PHOTO_UNPROCESSABLE, vm.state.value.message)
        assertTrue(uploader.uploads.isEmpty())
    }

    @Test
    fun `upload failures map to specific messages`() {
        val vm = loaded()
        val expected = listOf(
            FailureReason.PAYLOAD_TOO_LARGE to BodyMessage.PHOTO_TOO_LARGE,
            FailureReason.BAD_REQUEST to BodyMessage.FILE_REJECTED,
            FailureReason.UPLOAD_LINK_EXPIRED to BodyMessage.UPLOAD_EXPIRED,
            FailureReason.CONFLICT to BodyMessage.UPLOAD_INCOMPLETE,
        )
        expected.forEach { (reason, message) ->
            preparer.result = PrepareResult.Ready(tempImage())
            uploader.result = DataResult.Failure(reason)
            vm.dismissMessage()
            vm.addPhoto("content://picked/1")
            assertEquals(reason.name, message, vm.state.value.message)
        }
        assertTrue(repository.added.isEmpty())
    }
}
