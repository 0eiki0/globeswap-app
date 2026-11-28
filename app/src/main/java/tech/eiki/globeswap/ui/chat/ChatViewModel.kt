package tech.eiki.globeswap.ui.chat

import android.util.Log
import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import tech.eiki.globeswap.R
import tech.eiki.globeswap.data.ConversationDetail
import tech.eiki.globeswap.data.PhotoInfo
import tech.eiki.globeswap.data.ReplyOutbox
import tech.eiki.globeswap.data.ReportReason
import tech.eiki.globeswap.data.ServiceLocator
import tech.eiki.globeswap.data.userMessage
import tech.eiki.globeswap.notifications.NewPhotoNotifier
import tech.eiki.globeswap.util.appString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ChatViewModel(savedStateHandle: SavedStateHandle) : ViewModel() {
    private val repo = ServiceLocator.repository
    private val conversationId: String = checkNotNull(savedStateHandle["conversationId"])

    /** Loading = noch nichts geladen, Missing = gelöscht oder nicht (mehr) zugänglich. */
    sealed interface DetailState {
        data object Loading : DetailState
        data object Missing : DetailState
        data class Loaded(val detail: ConversationDetail) : DetailState
    }

    val detail: StateFlow<DetailState> = repo.observeConversation(conversationId)
        .map { if (it == null) DetailState.Missing else DetailState.Loaded(it) }
        .catch { e -> Log.e(TAG, "Unterhaltung", e) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DetailState.Loading)

    fun photoUrl(photoId: String) = repo.photoUrl(photoId)

    private val outbox = ServiceLocator.outbox

    /**
     * Die eigene Antwort, solange sie noch hochgeladen wird oder fehlgeschlagen ist. Ist sie angekommen,
     * bleibt sie stehen, bis der Chat vom Server sie zeigt (dann ist der Zug beim Gegenüber).
     */
    val pending: StateFlow<ReplyOutbox.Pending?> = combine(outbox.pending, detail) { all, detail ->
        val entry = all[conversationId]
        when {
            entry == null -> null
            detail == DetailState.Missing -> { outbox.discard(conversationId); null }
            entry.state == ReplyOutbox.State.SENT && (detail as? DetailState.Loaded)?.detail?.conversation?.lastFromMe == true -> {
                outbox.clearSent(conversationId)
                null
            }
            else -> entry
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), outbox.pending.value[conversationId])

    private val _toasts = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toasts: SharedFlow<String> = _toasts.asSharedFlow()

    /** Die Antwort steht sofort im Chat; hochgeladen wird im Hintergrund. */
    fun reply(jpeg: ByteArray, info: PhotoInfo = PhotoInfo()) = outbox.send(conversationId, jpeg, info)

    fun retryReply() = outbox.retry(conversationId)

    fun discardReply() = outbox.discard(conversationId)

    fun markSeen() = launchSafely(null) {
        repo.markSeen(conversationId)
        NewPhotoNotifier.clearIfAllRead(ServiceLocator.appContext)
    }

    fun report(reason: ReportReason, messageId: String?, alsoBlock: Boolean, onBlocked: () -> Unit) =
        launchSafely(R.string.could_not_report) {
            repo.report(conversationId, messageId, reason)
            if (alsoBlock) {
                repo.block(conversationId)
                onBlocked()
            }
            _toasts.emit(appString(R.string.report_sent))
        }

    fun block(onBlocked: () -> Unit) = launchSafely(R.string.could_not_block) {
        repo.block(conversationId)
        _toasts.emit(appString(R.string.person_blocked))
        onBlocked()
    }

    fun deleteChat(onDeleted: () -> Unit) = launchSafely(R.string.could_not_delete_chat) {
        repo.deleteConversation(conversationId)
        outbox.discard(conversationId)
        _toasts.emit(appString(R.string.chat_deleted))
        onDeleted()
    }

    fun deletePhoto(messageId: String) = launchSafely(R.string.could_not_delete_photo) {
        repo.deleteMessage(conversationId, messageId)
        _toasts.emit(appString(R.string.photo_deleted))
    }

    /** Reaktion auf ein Foto des Gegenübers setzen; dasselbe Emoji noch einmal entfernt sie. */
    fun react(messageId: String, emoji: String) = launchSafely(R.string.could_not_react) {
        repo.react(conversationId, messageId, emoji)
    }

    fun endChat() = launchSafely(R.string.could_not_end_chat) {
        repo.endConversation(conversationId)
        _toasts.emit(appString(R.string.chat_ended_toast))
    }

    private fun launchSafely(@StringRes errorMessage: Int?, block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Fehler", e)
                if (errorMessage != null) _toasts.emit(appString(R.string.error_with_reason, appString(errorMessage), e.userMessage()))
            }
        }
    }

    private companion object {
        const val TAG = "ChatViewModel"
    }
}
