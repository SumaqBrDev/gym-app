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

/**
 * Holds the view models of the signed-in member's screens. It lives as long as the activity, so they survive rotation,
 * but it belongs to one member at a time: another member asking for a store, or [clear] on sign-out, destroys every
 * view model of the previous one, so no data of a member can linger in memory or be shown to the next.
 */
class MemberViewModelStores : ViewModel() {
    private var memberId: String? = null
    private var store: ViewModelStore? = null

    fun storeFor(memberId: String): ViewModelStore {
        if (this.memberId != memberId) clear()
        this.memberId = memberId
        return store ?: ViewModelStore().also { store = it }
    }

    /** Destroys the current member's view models. */
    fun clear() {
        store?.clear()
        store = null
        memberId = null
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

/** Runs [content] with view models scoped to the signed-in member [memberId]. */
@Composable
fun MemberScope(memberId: String, content: @Composable () -> Unit) {
    val stores = viewModel<MemberViewModelStores>()
    val activity = checkNotNull(LocalViewModelStoreOwner.current) as HasDefaultViewModelProviderFactory
    val store = stores.storeFor(memberId)
    val owner = remember(store) { MemberViewModelOwner(store, activity) }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner, content = content)
}

/** Destroys the member view models as soon as no member is signed in. Always composed, whatever screen is showing. */
@Composable
fun ForgetMemberOnSignOut(memberId: String?) {
    val stores = viewModel<MemberViewModelStores>()
    LaunchedEffect(memberId) { if (memberId == null) stores.clear() }
}
