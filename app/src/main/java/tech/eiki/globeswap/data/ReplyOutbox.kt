package tech.eiki.globeswap.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/**
 * Warteschlange für Chat-Antworten: Das Foto steht sofort im Chat und wird im Hintergrund
 * ([ReplyWorker]) hochgeladen – auch wenn man den Chat verlässt, das Netz kurz weg ist oder die App beendet wird.
 * Pro Unterhaltung gibt es höchstens eine offene Antwort, denn es wird immer im Wechsel geantwortet.
 * Foto und Merkmale liegen bis zum Erfolg in `filesDir/outbox`.
 */
class ReplyOutbox(
    context: Context,
    private val repo: SwapRepository,
    private val scope: CoroutineScope,
    /** Startet bzw. beendet das Hochladen; austauschbar für Tests. */
    private val scheduler: Scheduler = WorkScheduler(context.applicationContext),
) {
    enum class State {
        /** Wird hochgeladen oder wartet auf Netz. */
        SENDING,

        /** Endgültig fehlgeschlagen; nochmal versuchen oder verwerfen. */
        FAILED,

        /** Beim Server angekommen; bleibt sichtbar, bis der Chat das echte Foto zeigt. */
        SENT,
    }

    class Pending(val conversationId: String, val jpeg: ByteArray, val state: State, val error: String = "")

    interface Scheduler {
        fun start(conversationId: String, replace: Boolean)
        fun cancel(conversationId: String)
    }

    private class WorkScheduler(private val context: Context) : Scheduler {
        override fun start(conversationId: String, replace: Boolean) = ReplyWorker.enqueue(context, conversationId, replace)
        override fun cancel(conversationId: String) = ReplyWorker.cancel(context, conversationId)
    }

    @Serializable
    private data class Meta(val conversationId: String, val info: PhotoInfo = PhotoInfo(), val error: String? = null)

    private val dir = File(context.applicationContext.filesDir, "outbox")
    private val json = Json { ignoreUnknownKeys = true }
    private val loaded = CompletableDeferred<Unit>()
    private val _pending = MutableStateFlow<Map<String, Pending>>(emptyMap())
    val pending: StateFlow<Map<String, Pending>> = _pending.asStateFlow()

    init {
        // Nach einem Neustart der App: offene Antworten wieder anzeigen und weiter hochladen.
        scope.launch {
            try {
                val restored = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty().mapNotNull { metaFile ->
                    runCatching {
                        val meta = json.decodeFromString(Meta.serializer(), metaFile.readText())
                        val jpeg = photoFile(meta.conversationId).readBytes()
                        val state = if (meta.error != null) State.FAILED else State.SENDING
                        Pending(meta.conversationId, jpeg, state, meta.error.orEmpty())
                    }.onFailure { Log.w(TAG, "Kaputter Eintrag ${metaFile.name}", it) }.getOrNull()
                }
                _pending.update { current -> restored.associateBy { it.conversationId } + current }
                restored.filter { it.state == State.SENDING }.forEach { scheduler.start(it.conversationId, replace = false) }
            } finally {
                loaded.complete(Unit)
            }
        }
    }

    /** Legt die Antwort ab, zeigt sie sofort an und startet das Hochladen. */
    fun send(conversationId: String, jpeg: ByteArray, info: PhotoInfo) {
        _pending.update { it + (conversationId to Pending(conversationId, jpeg, State.SENDING)) }
        scope.launch {
            loaded.await()
            dir.mkdirs()
            photoFile(conversationId).writeBytes(jpeg)
            writeMeta(Meta(conversationId, info))
            scheduler.start(conversationId, replace = true)
        }
    }

    fun retry(conversationId: String) {
        val entry = _pending.value[conversationId]?.takeIf { it.state == State.FAILED } ?: return
        _pending.update { it + (conversationId to Pending(conversationId, entry.jpeg, State.SENDING)) }
        scope.launch {
            readMeta(conversationId)?.let { writeMeta(it.copy(error = null)) }
            scheduler.start(conversationId, replace = true)
        }
    }

    fun discard(conversationId: String) {
        if (conversationId !in _pending.value) return
        scheduler.cancel(conversationId)
        _pending.update { it - conversationId }
        scope.launch { deleteFiles(conversationId) }
    }

    /** Der Chat zeigt das Foto vom Server – die lokale Kopie wird nicht mehr gebraucht. */
    fun clearSent(conversationId: String) {
        _pending.update { map -> if (map[conversationId]?.state == State.SENT) map - conversationId else map }
    }

    /**
     * Lädt die Antwort hoch (aufgerufen von [ReplyWorker]). Liefert false, wenn später noch einmal versucht
     * werden soll; mit [lastAttempt] wird ein Fehler stattdessen endgültig.
     */
    suspend fun upload(conversationId: String, lastAttempt: Boolean): Boolean {
        loaded.await()
        val meta = readMeta(conversationId) ?: return true // inzwischen verworfen
        if (meta.error != null) return true
        val jpeg = runCatching { photoFile(conversationId).readBytes() }.getOrNull() ?: return true
        return try {
            repo.reply(conversationId, jpeg, meta.info)
            markSent(conversationId, jpeg)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            when {
                // Die Antwort kam schon an, nur die Rückmeldung ging verloren (z. B. Verbindung abgebrochen).
                e.code == "not_your_turn" && alreadyArrived(conversationId) -> { markSent(conversationId, jpeg); true }
                (e.status >= 500 || e.status == 408 || e.status == 429) && !lastAttempt -> false
                else -> { markFailed(conversationId, meta, jpeg, e); true }
            }
        } catch (e: IOException) {
            if (lastAttempt) markFailed(conversationId, meta, jpeg, e)
            lastAttempt
        }
    }

    private suspend fun alreadyArrived(conversationId: String): Boolean =
        runCatching { repo.fetchConversation(conversationId).conversation.lastFromMe }.getOrDefault(false)

    private fun markSent(conversationId: String, jpeg: ByteArray) {
        deleteFiles(conversationId)
        _pending.update { it + (conversationId to Pending(conversationId, jpeg, State.SENT)) }
    }

    private fun markFailed(conversationId: String, meta: Meta, jpeg: ByteArray, e: Exception) {
        Log.w(TAG, "Antwort nicht gesendet", e)
        val error = e.userMessage()
        writeMeta(meta.copy(error = error))
        _pending.update { it + (conversationId to Pending(conversationId, jpeg, State.FAILED, error)) }
    }

    private fun readMeta(conversationId: String): Meta? =
        runCatching { json.decodeFromString(Meta.serializer(), metaFile(conversationId).readText()) }.getOrNull()

    private fun writeMeta(meta: Meta) = metaFile(meta.conversationId).writeText(json.encodeToString(Meta.serializer(), meta))

    private fun deleteFiles(conversationId: String) {
        photoFile(conversationId).delete()
        metaFile(conversationId).delete()
    }

    private fun fileName(conversationId: String) = conversationId.replace(Regex("[^A-Za-z0-9_-]"), "_")
    private fun photoFile(conversationId: String) = File(dir, fileName(conversationId) + ".jpg")
    private fun metaFile(conversationId: String) = File(dir, fileName(conversationId) + ".json")

    private companion object {
        const val TAG = "ReplyOutbox"
    }
}
