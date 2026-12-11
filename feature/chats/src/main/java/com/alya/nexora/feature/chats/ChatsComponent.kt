package com.alya.nexora.feature.chats

import android.content.Context
import com.arkivanov.decompose.ComponentContext
import com.arkivanov.mvikotlin.core.instancekeeper.getStore
import com.arkivanov.mvikotlin.core.store.StoreFactory
import com.arkivanov.mvikotlin.extensions.coroutines.stateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import com.alya.nexora.core.common.push.NotificationLocalStore
import com.alya.nexora.core.database.OfflineWarmup
import com.alya.nexora.core.database.SessionMetadataStore
import com.alya.nexora.core.models.Folder
import com.alya.nexora.core.models.Message
import com.alya.nexora.core.models.PeerId
import com.alya.nexora.network.bridge.MtprotoClient
import com.alya.nexora.network.bridge.session.ProxyConnectionStatus
import com.alya.nexora.network.http.MediaRepository

@OptIn(ExperimentalCoroutinesApi::class)
class ChatsComponent(
    componentContext: ComponentContext,
    storeFactory: StoreFactory,
    private val client: MtprotoClient,
    warmup: OfflineWarmup?,
    sessionStore: SessionMetadataStore?,
    notifications: NotificationLocalStore? = null,
    val mediaRepository: MediaRepository? = null,
    private val onOpenChat: (PeerId, Boolean, Int) -> Unit,
    private val onOpenProfile: (PeerId) -> Unit = {},
    private val onOpenSelfProfile: () -> Unit = {},
    private val onOpenSettings: () -> Unit = {},
    private val onOpenProxy: () -> Unit = {},
    private val onOpenFolders: () -> Unit = {},
    val accountMenuItems: List<AccountMenuItem> = emptyList(),
    private val onSwitchAccount: (Long) -> Unit = {},
    private val onAddAccount: () -> Unit = {},
) : ComponentContext by componentContext {
    private val store = instanceKeeper.getStore {
        ChatsStoreFactory(storeFactory, client, warmup, sessionStore, notifications).create()
    }

    val state: StateFlow<ChatsStore.State> = store.stateFlow

    internal suspend fun observeConnectionStatus(context: Context) {
        withContext(Dispatchers.Main.immediate) {
            client.observeConnectionStatus(context).collect { status ->
                store.accept(ChatsStore.Intent.ConnectionStatusChanged(status))
            }
        }
    }

    fun onRefresh() = store.accept(ChatsStore.Intent.Refresh)

    fun onLoadMore() = store.accept(ChatsStore.Intent.LoadMore)

    fun onQueryChanged(value: String) = store.accept(ChatsStore.Intent.QueryChanged(value))

    fun onRetrySearch() = store.accept(ChatsStore.Intent.RetrySearch)

    fun onMarkRead(chatIds: List<PeerId>) = store.accept(ChatsStore.Intent.MarkRead(chatIds))

    fun onMarkUnread(
        chatId: PeerId,
        unread: Boolean,
    ) = store.accept(ChatsStore.Intent.MarkUnread(chatId, unread))

    fun onFolderSelected(
        folderId: Int?,
        folder: Folder?,
    ) = store.accept(ChatsStore.Intent.FolderSelected(folderId, folder))

    fun onFolderUnderfilled(
        folderId: Int,
        remainingPages: Int,
    ) = store.accept(ChatsStore.Intent.FolderUnderfilled(folderId, remainingPages))

    fun onChatClick(id: PeerId) {
        openChat(id, messageId = 0)
    }

    fun onSearchMessageClick(message: Message) {
        val (peer, messageId) = searchMessageJump(message)
        openChat(peer, messageId)
    }

    private fun openChat(
        id: PeerId,
        messageId: Int,
    ) {
        val forum = state.value.chat(id)?.isForum == true
        onOpenChat(id, forum, messageId)
    }

    fun onPeerProfile(id: PeerId) = onOpenProfile(id)

    fun onOpenSelfProfile() = onOpenSelfProfile.invoke()

    fun onOpenSettings() = onOpenSettings.invoke()

    fun onOpenProxy() = onOpenProxy.invoke()

    fun onOpenFolders() = onOpenFolders.invoke()

    fun switchAccount(userId: Long) = onSwitchAccount(userId)

    fun addAccount() = onAddAccount()

    fun proxyConnectionStatus(): ProxyConnectionStatus = client.proxyConnectionStatus()
}
