package dev.webview.speech

import org.junit.Assert.*
import org.junit.Test

internal class SpeechTest : Output, Timer {
    private val hi = Choice("hi", "Hindi", "hi-IN", true, false)
    private val en = Choice("en", "English", "en-US", true, true)
    private val remote = Choice("remote", "Remote", "ml-IN", false, false)
    private val a = Request("a", "पशु", "hi-IN")
    private val events = mutableListOf<String>()
    private var snapshot = emptyList<Choice>()
    private val timers = mutableMapOf<Long, () -> Unit>()
    private val fake = Fake()
    private val speech = Speech({ fake }, this, this, false)

    private class Fake : Engine {
        lateinit var ready: (List<Choice>?, Int) -> Unit
        lateinit var emit: (String, Progress) -> Unit
        val calls = mutableListOf<Triple<String, Request, Choice>>()
        var stops = 0
        var closed = 0
        var failure: String? = null
        var defer = false
        val replies = mutableListOf<(String?) -> Unit>()
        override fun open(ready: (List<Choice>?, Int) -> Unit, progress: (String, Progress) -> Unit) {
            this.ready = ready
            emit = progress
        }
        override fun speak(nativeId: String, request: Request, choice: Choice, submitted: (String?) -> Unit) {
            calls.add(Triple(nativeId, request, choice))
            if (defer) replies += submitted else submitted(failure)
        }
        override fun stop() { stops++ }
        override fun close() { closed++ }
    }

    override fun schedule(ms: Long, action: () -> Unit): () -> Unit {
        timers[ms] = action
        return { timers.remove(ms) }
    }
    override fun voices(list: List<Choice>, limit: Int) { snapshot = list }
    override fun event(id: String, type: String, error: String?) { events += "$id:${error ?: type}" }
    private fun ready() = fake.ready(listOf(hi, en, remote), 4000)

    @Test fun delayedInitAndDuplicateCallbacks() {
        speech.submit(a)
        assertTrue(fake.calls.isEmpty())
        ready()
        ready()
        assertEquals(1, fake.calls.size)
        assertTrue(events.isEmpty())
        for (p in listOf(Progress.START, Progress.START, Progress.DONE, Progress.ERROR)) fake.emit("1", p)
        assertEquals(listOf("a:start", "a:end"), events)
        assertTrue(timers.isEmpty())
    }

    @Test fun failedInitAndRetry() {
        speech.submit(a)
        fake.ready(null, 0)
        assertEquals(1, fake.closed)
        assertEquals(listOf("a:synthesis-unavailable"), events)
        speech.submit(a.copy(id = "b"))
        ready()
        assertEquals("b", fake.calls.single().second.id)
    }

    @Test fun absentEngine() {
        Speech({ error("absent") }, this, this, false).submit(a)
        assertEquals(listOf("a:synthesis-unavailable"), events)
    }

    @Test fun teardownWhileLoading() {
        speech.submit(a)
        speech.close()
        speech.close()
        ready()
        assertTrue(fake.calls.isEmpty() && events.isEmpty() && timers.isEmpty())
        assertEquals(1, fake.closed)
    }

    @Test fun cancelDuringInitDoesNotCancelReplacement() {
        speech.submit(a)
        speech.cancel()
        speech.submit(a.copy(id = "b"))
        ready()
        assertEquals("b", fake.calls.single().second.id)
    }

    @Test fun cancelDuringPlaybackAndIgnoreStaleProgress() {
        speech.submit(a)
        ready()
        fake.emit("1", Progress.START)
        speech.cancel()
        speech.submit(a.copy(id = "b"))
        fake.emit("1", Progress.DONE)
        fake.emit("2", Progress.START)
        fake.emit("2", Progress.STOP)
        assertEquals(listOf("a:start", "b:start", "b:interrupted"), events)
        assertEquals(1, fake.stops)
    }

    @Test fun nativeSlotRejectsConcurrentRequestsAndDoesNotFlush() {
        speech.submit(a)
        speech.submit(a.copy(id = "b"))
        ready()
        assertEquals(listOf("b:not-allowed"), events)
        assertEquals(0, fake.stops)
        assertEquals("a", fake.calls.single().second.id)
    }

    @Test fun unavailableLanguageAndVoice() {
        speech.submit(a.copy(lang = "fr-FR"))
        ready()
        speech.submit(a.copy(id = "b", voice = "remote"))
        speech.submit(a.copy(id = "c", lang = "ml-IN"))
        assertEquals(listOf("a:language-unavailable", "b:voice-unavailable", "c:language-unavailable"), events)
        assertTrue(fake.calls.isEmpty())
    }

    @Test fun missingAndNetworkVoices() {
        speech.load()
        fake.ready(listOf(hi, remote, en.copy(installed = false)), 4000)
        assertEquals(listOf(hi), snapshot)
        speech.close()
        Speech({ fake }, this, this, true).submit(a.copy(voice = "remote"))
        ready()
        assertEquals(remote, fake.calls.single().third)
    }

    @Test fun localeFallbackAndExplicitSelection() {
        val gb = en.copy(id = "gb", lang = "en-GB", default = false)
        val list = listOf(gb, hi, en)
        assertEquals(gb, list.resolve(a.copy(lang = "en-GB")))
        assertEquals(en, list.resolve(a.copy(lang = "en-CA")))
        assertEquals(en, list.resolve(a.copy(lang = "")))
        assertEquals(gb, list.resolve(a.copy(voice = "gb")))
        assertNull(list.resolve(a.copy(lang = "de-DE")))
        assertNull(listOf(en.copy(lang = "zh-Hant")).resolve(a.copy(lang = "zh-Hans")))
    }

    @Test fun engineLengthLimitDoesNotTruncateOrBlock() {
        speech.submit(a.copy(text = "abcdef"))
        fake.ready(listOf(hi), 5)
        speech.submit(a.copy(id = "b", text = "12345"))
        assertEquals(listOf("a:text-too-long"), events)
        assertEquals("12345", fake.calls.single().second.text)
    }

    @Test fun immediateFailureAndPerRequestSettings() {
        fake.failure = "voice-unavailable"
        speech.submit(a.copy(rate = 2f, pitch = 0.4f, volume = 0.5f))
        ready()
        fake.failure = null
        speech.submit(a)
        fake.emit("1", Progress.ERROR)
        fake.emit("2", Progress.DONE)
        assertEquals(listOf("a:voice-unavailable", "a:end"), events)
        assertEquals(a, fake.calls.last().second)
        assertNotEquals(fake.calls.first().first, fake.calls.last().first)
    }

    @Test fun delayedSubmissionFailureCannotEndReplacementOrDuplicateTerminal() {
        fake.defer = true
        speech.submit(a)
        ready()
        speech.cancel()
        speech.submit(a.copy(id = "b"))
        fake.replies[0]("voice-unavailable")
        fake.emit("1", Progress.ERROR)
        fake.emit("2", Progress.START)
        fake.emit("2", Progress.DONE)
        fake.replies[1]("synthesis-failed")
        assertEquals(listOf("b:start", "b:end"), events)
        assertEquals(1, fake.stops)
        assertTrue(timers.isEmpty())
    }

    @Test fun initializationTimeoutDiscardsLateReady() {
        speech.submit(a)
        timers.getValue(10000)()
        ready()
        assertEquals(listOf("a:synthesis-unavailable"), events)
        assertTrue(fake.calls.isEmpty())
    }

    @Test fun playbackTimeoutStopsAndRecovers() {
        speech.submit(a)
        ready()
        fake.emit("1", Progress.START)
        assertFalse(timers.containsKey(15000))
        timers.getValue(180000)()
        fake.emit("1", Progress.DONE)
        assertEquals(1, fake.stops)
        speech.submit(a.copy(id = "b"))
        ready()
        fake.emit("2", Progress.NETWORK)
        assertEquals(listOf("a:start", "a:synthesis-failed", "b:network"), events)
    }

    @Test fun acceptedButDeadEngineGetsDiscardedBeforeRetry() {
        speech.submit(a)
        ready()
        timers.getValue(15000)()
        assertEquals(1, fake.closed)
        assertTrue(snapshot.isEmpty())
        fake.emit("1", Progress.START)
        speech.submit(a.copy(id = "b"))
        ready()
        fake.emit("2", Progress.DONE)
        assertEquals(listOf("a:synthesis-failed", "b:end"), events)
    }

    @Test fun exactOriginsAndEffectivePorts() {
        assertEquals("https://a.test", origin("HTTPS://A.TEST:443"))
        assertEquals("https://a.test:8443", origin("https://A.test:8443"))
        assertNotEquals(origin("https://a.test"), origin("https://a.test:8443"))
        assertNotEquals(origin("https://a.test"), origin("https://a.test.evil.org"))
        assertEquals("https://127.0.0.1", origin("https://127.0.0.1"))
    }

    @Test fun rejectAmbiguousRules() {
        for (bad in listOf("", "*", "https://*.test", "https://a.test/", "https://a.test?x",
            "https://a.test#", "https://name@a.test", "http://a.test", "file:///x", "data:text/plain,x",
            "https://a.test:0", "https://a.test:65536", "https://a.test:", "https://a.test:0443",
            "https://a.test.", "https://a.test/a", "https://127.1", "https://010.0.0.1",
            "https://0x7f000001", "https://a.test%2fevil", "https://a.test\\@evil.org")) {
            assertNull(bad, origin(bad))
        }
    }
}
