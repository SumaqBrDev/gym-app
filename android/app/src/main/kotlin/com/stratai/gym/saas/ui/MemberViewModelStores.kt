package com.stratai.gym.saas.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/**
 * Holds the view models of the signed-in member's screens. It lives as long as the activity, so they survive rotation,
 * but it belongs to one member at a time: another member asking for a store, or [clear] on sign-out, destroys every
 * view model of the previous one, so no data of a member can linger in memory or be shown to the next. The image
 * caches are wiped at the same moments, because private photos and avatars would otherwise outlive the session.
 */
@HiltViewModel
class MemberViewModelStores @Inject constructor(private val imageCaches: ImageCacheCleaner) : ViewModel() {
    private var memberId: String? = null
    private var store: ViewModelStore? = null
    private val retired = mutableListOf<ViewModelStore>()

    /**
     * The store of [memberId]. Asking for another member retires the previous store but does not destroy it: this runs
     * while a screen is composed, which must stay free of side effects, so [releaseRetired] does it afterwards.
     */
    fun storeFor(memberId: String): ViewModelStore {
        if (this.memberId != memberId) {
            store?.let { retired += it }
            store = null
        }
        this.memberId = memberId
        return store ?: ViewModelStore().also { store = it }
    }

    /** Destroys the view models of every member that is no longer the current one. */
    fun releaseRetired() {
        if (retired.isEmpty()) return
        destroyRetired()
        imageCaches.clear()
    }

    private fun destroyRetired() {
        retired.forEach { it.clear() }
        retired.clear()
    }

    /** Destroys the view models of every member, current or retired. */
    fun clear() {
        destroyRetired()
        store?.clear()
        store = null
        memberId = null
        imageCaches.clear()
    }

    override fun onCleared() = clear()
}

/** Gives view models created inside it to [store], with the factory and extras of the activity (Hilt). */
private class MemberViewModelOwner(
    override val viewModelStore: ViewModelStore,
    private val base: HasDefaultViewModelProviderFactory,
) : ViewModelStoreOwner, HasDefaultViewModelProviderFactory {
    override val defaultViewModelProviderFactory: ViewModelProvider.Factory get() = base.defaultViewModelProviderFactory
    override val defaultViewModelCreationExtras: CreationExtras get() = base.defaultViewModelCreationExtras
}

/** The activity's owner when it supplies the default factory and extras (Hilt does), or a clear failure. */
internal fun requireFactoryOwner(owner: ViewModelStoreOwner?): HasDefaultViewModelProviderFactory {
    checkNotNull(owner) { "MemberScope needs a ViewModelStoreOwner (the activity) in LocalViewModelStoreOwner" }
    return owner as? HasDefaultViewModelProviderFactory
        ?: error("MemberScope needs an owner that implements HasDefaultViewModelProviderFactory, such as a ComponentActivity; got ${owner::class.java.name}")
}

/** Runs [content] with view models scoped to the signed-in member [memberId]. */
@Composable
fun MemberScope(memberId: String, content: @Composable () -> Unit) {
    val stores = viewModel<MemberViewModelStores>()
    val activity = requireFactoryOwner(LocalViewModelStoreOwner.current)
    val store = stores.storeFor(memberId)
    // The previous member's view models are destroyed once this composition is committed, not during it.
    LaunchedEffect(store) { stores.releaseRetired() }
    val owner = remember(store) { MemberViewModelOwner(store, activity) }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner, content = content)
}

/** Destroys the member view models as soon as no member is signed in. Always composed, whatever screen is showing. */
@Composable
fun ForgetMemberOnSignOut(memberId: String?) {
    val stores = viewModel<MemberViewModelStores>()
    LaunchedEffect(memberId) { if (memberId == null) stores.clear() }
}
