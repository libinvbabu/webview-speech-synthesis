package dev.webview.speech

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Base64
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A binding owns one serial lane. Only the main looper enqueues tasks. Its queue
 * contains at most one init/discovery, one stop and one replaceable submission.
 * An unresponsive service keeps its permit until teardown actually returns.
 */
internal class AndroidEngine(
    private val main: Handler,
    private val slots: Semaphore = processSlots,
    private val create: ((Boolean) -> Unit) -> TtsProvider
) : Engine {
    constructor(context: Context, main: Handler) : this(main, create = { PlatformTts(context, it) })

    private companion object {
        val processSlots = Semaphore(8)
    }

    private val worker = ThreadPoolExecutor(
        1, 1, 10, TimeUnit.SECONDS, ArrayBlockingQueue(4),
        java.util.concurrent.ThreadFactory { task -> Thread(task, "WebViewSpeech-TTS") }
    ).apply { allowCoreThreadTimeOut(true) }
    private val initialized = AtomicBoolean()
    private var client: TtsProvider? = null // worker only
    private val stopTask = Runnable { runCatching { client?.stop() } }

    @Volatile private var closed = false
    @Volatile private var active: String? = null
    private var acquired = false
    private var pending: Runnable? = null
    private var onReady: ((List<Choice>?, Int) -> Unit)? = null
    private var onProgress: ((String, Progress) -> Unit)? = null
    private var onSubmission: ((String?) -> Unit)? = null

    override fun open(ready: (List<Choice>?, Int) -> Unit, progress: (String, Progress) -> Unit) {
        check(!closed && !acquired)
        onReady = ready
        onProgress = progress
        acquired = slots.tryAcquire()
        if (!acquired) {
            main.post { deliver(null) }
            return
        }
        worker.execute {
            if (!closed) try {
                client = create(::initialize)
            } catch (_: RuntimeException) {
                main.post { deliver(null) }
            }
        }
    }

    private fun initialize(ok: Boolean) {
        // An asynchronous callback can even race the constructor. Discovery
        // always runs behind construction and never holds a lock needed by UI.
        if (!initialized.compareAndSet(false, true)) return
        main.post {
            if (closed) return@post
            if (!ok) return@post deliver(null)
            worker.execute {
                if (closed) return@execute
                val data = try { client?.discover(::report) } catch (_: RuntimeException) { null }
                main.post { deliver(data) }
            }
        }
    }

    private fun deliver(data: Pair<List<Choice>, Int>?) {
        val callback = onReady ?: return
        onReady = null
        callback(data?.first, data?.second ?: 0)
    }

    private fun report(id: String, progress: Progress) {
        main.post {
            if (active == id) onProgress?.invoke(id, progress)
        }
    }

    override fun speak(nativeId: String, request: Request, choice: Choice, submitted: (String?) -> Unit) {
        check(acquired && !closed)
        active = nativeId
        onSubmission = submitted
        val task = Runnable {
            if (active != nativeId) return@Runnable
            val error = try {
                val provider = checkNotNull(client)
                val failure = provider.configure(request, choice)
                // Setup can block in a remote service across Stop, timeout or close.
                if (active != nativeId) return@Runnable
                failure ?: provider.speak(nativeId, request)
            } catch (_: RuntimeException) { "synthesis-failed" }
            main.post {
                if (active == nativeId) {
                    pending = null
                    val callback = onSubmission
                    onSubmission = null
                    callback?.invoke(error)
                }
            }
        }
        pending = task
        worker.execute(task)
    }

    override fun stop() {
        if (closed || !acquired) return
        active = null
        onSubmission = null
        pending?.let { worker.remove(it) }
        pending = null
        // Coalesce repeated stops while setup or a previous stop is stalled.
        worker.remove(stopTask)
        worker.execute(stopTask)
    }

    override fun close() {
        if (closed) return
        closed = true
        active = null
        onReady = null
        onProgress = null
        onSubmission = null
        pending = null
        if (acquired) {
            val mustStop = worker.remove(stopTask)
            worker.queue.clear()
            worker.execute {
                try {
                    if (mustStop) stopTask.run()
                    runCatching { client?.shutdown() }
                } finally {
                    client = null
                    slots.release()
                }
            }
        }
        worker.shutdown()
    }
}

/** Synchronous Android calls. The adapter owns the client and serializes every call. */
internal interface TtsProvider {
    fun discover(progress: (String, Progress) -> Unit): Pair<List<Choice>, Int>
    fun configure(request: Request, choice: Choice): String?
    fun speak(nativeId: String, request: Request): String?
    fun stop()
    fun shutdown()
}

private class PlatformTts(context: Context, initialized: (Boolean) -> Unit) : TtsProvider {
    private val tts = TextToSpeech(context) { initialized(it == TextToSpeech.SUCCESS) }
    private val voices = mutableMapOf<String, Voice>()
    private val prefix = UUID.randomUUID().toString() + ":"

    override fun discover(progress: (String, Progress) -> Unit): Pair<List<Choice>, Int> {
        check(tts.setOnUtteranceProgressListener(Listener(prefix, progress)) == TextToSpeech.SUCCESS)
        val default = tts.defaultVoice
        val available = checkNotNull(tts.voices).mapNotNull { voice ->
            val lang = voice.locale.toLanguageTag()
            if (voice.name.length !in 1..160 || voice.locale.language.isEmpty() ||
                lang.length > 64) return@mapNotNull null
            val key = "$lang\u0000${voice.name}".toByteArray()
            val id = "urn:android-tts:" + Base64.encodeToString(
                key, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
            )
            if (id.length > 768) return@mapNotNull null
            voices[id] = voice
            Choice(id, voice.name, lang, !voice.isNetworkConnectionRequired,
                voice == default, TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in voice.features.orEmpty())
        }
        return available to TextToSpeech.getMaxSpeechInputLength()
    }

    override fun configure(request: Request, choice: Choice): String? {
        val voice = voices[choice.id] ?: return "voice-unavailable"
        // setLanguage after setVoice might switch to a network or unrelated default.
        if (tts.isLanguageAvailable(voice.locale) < TextToSpeech.LANG_AVAILABLE) return "language-unavailable"
        if (tts.setVoice(voice) != TextToSpeech.SUCCESS || tts.voice != voice) return "voice-unavailable"
        if (tts.setSpeechRate(request.rate) != TextToSpeech.SUCCESS ||
            tts.setPitch(request.pitch) != TextToSpeech.SUCCESS) return "invalid-argument"
        return null
    }

    override fun speak(nativeId: String, request: Request): String? {
        val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, request.volume) }
        return if (tts.speak(request.text, TextToSpeech.QUEUE_ADD, params, prefix + nativeId) == TextToSpeech.SUCCESS)
            null else "synthesis-failed"
    }

    override fun stop() { tts.stop() }
    override fun shutdown() { tts.shutdown() }

    private class Listener(
        private val prefix: String,
        private val progress: (String, Progress) -> Unit
    ) : UtteranceProgressListener() {
        private fun send(id: String?, type: Progress) {
            if (id != null && id.startsWith(prefix)) progress(id.removePrefix(prefix), type)
        }
        override fun onStart(utteranceId: String?) = send(utteranceId, Progress.START)
        override fun onDone(utteranceId: String?) = send(utteranceId, Progress.DONE)
        @Deprecated("Legacy engine callback")
        override fun onError(utteranceId: String?) = send(utteranceId, Progress.ERROR)
        override fun onError(utteranceId: String?, errorCode: Int) = send(utteranceId, when (errorCode) {
            TextToSpeech.ERROR_NETWORK, TextToSpeech.ERROR_NETWORK_TIMEOUT -> Progress.NETWORK
            TextToSpeech.ERROR_OUTPUT -> Progress.AUDIO
            TextToSpeech.ERROR_NOT_INSTALLED_YET -> Progress.MISSING
            else -> Progress.ERROR
        })
        override fun onStop(utteranceId: String?, interrupted: Boolean) = send(utteranceId, Progress.STOP)
    }
}
