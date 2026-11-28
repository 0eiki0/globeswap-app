package tech.eiki.globeswap.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Chat-Antworten stehen sofort im Chat und werden im Hintergrund hochgeladen. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ReplyOutboxTest {
    private lateinit var server: MockWebServer
    private lateinit var context: Application
    private lateinit var repo: SwapRepository
    private val started = mutableListOf<Pair<String, Boolean>>()
    private val cancelled = mutableListOf<String>()
    private val scheduler = object : ReplyOutbox.Scheduler {
        override fun start(conversationId: String, replace: Boolean) { started += conversationId to replace }
        override fun cancel(conversationId: String) { cancelled += conversationId }
    }
    private val photo = byteArrayOf(1, 2, 3, 4)
    private val outboxDir get() = File(context.filesDir, "outbox")

    @Before fun start() {
        server = MockWebServer().apply { start() }
        context = ApplicationProvider.getApplicationContext()
        ServiceLocator.initForTest(context, server.url("").toString().trimEnd('/'))
        repo = SwapRepository(ApiClient(context, server.url("").toString().trimEnd('/')))
        server.enqueue(MockResponse().setBody("""{"token":"t","userId":"u","publicId":"p"}"""))
    }

    @After fun stop() = server.shutdown()

    // Unconfined: alles läuft sofort, die Tests brauchen nicht zu warten.
    private fun outbox() = ReplyOutbox(context, repo, CoroutineScope(Dispatchers.Unconfined), scheduler)

    @Test
    fun replyShowsAtOnceAndIsUploaded() = runBlocking {
        val outbox = outbox()
        outbox.send("c1", photo, PhotoInfo(edited = true))
        assertEquals(ReplyOutbox.State.SENDING, outbox.pending.value["c1"]?.state)
        assertEquals(listOf("c1" to true), started)

        server.enqueue(MockResponse().setResponseCode(204))
        assertTrue(outbox.upload("c1", lastAttempt = false))
        server.takeRequest() // Anmeldung
        server.takeRequest().let {
            assertEquals("POST", it.method)
            assertEquals("/api/conversations/c1/messages", it.path)
            assertEquals("1", it.getHeader("X-Photo-Edited"))
            assertArrayEquals(photo, it.body.readByteArray())
        }
        // Angekommen: bleibt sichtbar, bis der Chat das echte Foto zeigt; die Dateien sind weg.
        assertEquals(ReplyOutbox.State.SENT, outbox.pending.value["c1"]?.state)
        assertTrue(outboxDir.listFiles().orEmpty().isEmpty())
        outbox.clearSent("c1")
        assertNull(outbox.pending.value["c1"])
    }

    @Test
    fun serverTroubleIsRetriedThenFails() = runBlocking {
        val outbox = outbox()
        outbox.send("c1", photo, PhotoInfo())
        server.enqueue(MockResponse().setResponseCode(503))
        assertFalse(outbox.upload("c1", lastAttempt = false)) // später nochmal
        assertEquals(ReplyOutbox.State.SENDING, outbox.pending.value["c1"]?.state)

        server.enqueue(MockResponse().setResponseCode(503))
        assertTrue(outbox.upload("c1", lastAttempt = true))
        assertEquals(ReplyOutbox.State.FAILED, outbox.pending.value["c1"]?.state)

        // Auch nach einem Neustart der App noch als fehlgeschlagen da – und wird nicht von selbst neu gestartet.
        started.clear()
        val restarted = outbox()
        assertEquals(ReplyOutbox.State.FAILED, restarted.pending.value["c1"]?.state)
        assertArrayEquals(photo, restarted.pending.value["c1"]?.jpeg)
        assertTrue(started.isEmpty())

        restarted.retry("c1")
        assertEquals(ReplyOutbox.State.SENDING, restarted.pending.value["c1"]?.state)
        assertEquals(listOf("c1" to true), started)
    }

    @Test
    fun openReplyContinuesAfterRestart() {
        outbox().send("c1", photo, PhotoInfo())
        started.clear()
        val restarted = outbox()
        assertEquals(ReplyOutbox.State.SENDING, restarted.pending.value["c1"]?.state)
        assertEquals(listOf("c1" to false), started) // läuft er noch, bleibt er unverändert
    }

    @Test
    fun rejectedPhotoFailsAtOnceAndCanBeDiscarded() = runBlocking {
        val outbox = outbox()
        outbox.send("c1", photo, PhotoInfo())
        server.enqueue(MockResponse().setResponseCode(422).setBody("""{"error":"rejected_content"}"""))
        assertTrue(outbox.upload("c1", lastAttempt = false))
        val failed = outbox.pending.value["c1"]
        assertEquals(ReplyOutbox.State.FAILED, failed?.state)
        assertTrue(failed!!.error.contains("nudity"))

        outbox.discard("c1")
        assertNull(outbox.pending.value["c1"])
        assertEquals(listOf("c1"), cancelled)
        assertTrue(outboxDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun lostResponseIsNotSentTwice() = runBlocking {
        val outbox = outbox()
        outbox.send("c1", photo, PhotoInfo())
        // Das Foto kam beim ersten Mal schon an, nur die Antwort ging verloren: jetzt "nicht dein Zug".
        server.enqueue(MockResponse().setResponseCode(409).setBody("""{"error":"not_your_turn"}"""))
        server.enqueue(MockResponse().setBody(
            """{"conversation":{"id":"c1","label":"x","lastMessageAt":1,"lastFromMe":true,"lastPhotoId":"p","unread":false,"blocked":false},"messages":[]}""",
        ))
        assertTrue(outbox.upload("c1", lastAttempt = false))
        assertEquals(ReplyOutbox.State.SENT, outbox.pending.value["c1"]?.state)
    }
}
