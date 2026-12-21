package dev.webview.speech

import java.util.Locale

internal const val MAX_TEXT = 4000

internal data class Choice(
    val id: String,
    val name: String,
    val lang: String,
    val local: Boolean,
    val default: Boolean,
    val installed: Boolean = true
)

internal data class Request(
    val id: String,
    val text: String,
    val lang: String = "",
    val voice: String = "",
    val rate: Float = 1f,
    val pitch: Float = 1f,
    val volume: Float = 1f
)

internal enum class Progress { START, DONE, ERROR, STOP, AUDIO, NETWORK, MISSING }

internal interface Engine {
    // Deliver all callbacks asynchronously on the owning thread.
    fun open(ready: (List<Choice>?, Int) -> Unit, progress: (String, Progress) -> Unit)
    fun speak(nativeId: String, request: Request, choice: Choice, submitted: (String?) -> Unit)
    fun stop()
    fun close()
}

internal fun interface Timer {
    fun schedule(ms: Long, action: () -> Unit): () -> Unit
}

internal interface Output {
    fun voices(list: List<Choice>, limit: Int)
    fun event(id: String, type: String, error: String? = null)
}

internal fun List<Choice>.resolve(request: Request): Choice? {
    if (request.voice.isNotEmpty()) return find { it.id == request.voice }
    val target = if (request.lang.isEmpty()) {
        firstOrNull { it.default }?.lang ?: Locale.getDefault().toLanguageTag()
    } else request.lang
    val locale = Locale.forLanguageTag(target)
    val matches = filter {
        val other = Locale.forLanguageTag(it.lang)
        other.language == locale.language &&
            (locale.script.isEmpty() || other.script.isEmpty() || locale.script == other.script)
    }
    return matches.minWithOrNull(compareBy<Choice>(
        { !it.lang.equals(target, true) }, { !it.local }, { !it.default }, { it.id }
    ))
}

/** One native slot. A document's FIFO lives entirely in the bundled script. */
internal class Speech(
    private val factory: () -> Engine,
    private val timer: Timer,
    private val output: Output,
    private val allowNetwork: Boolean
) {
    private var engine: Engine? = null
    private var choices: List<Choice>? = null
    private var limit = MAX_TEXT
    private var cancelInit: (() -> Unit)? = null
    private var cancelWatch: (() -> Unit)? = null
    private var current: Request? = null
    private var serial = 0L
    private var inFlight: String? = null
    private var started = false

    fun load() {
        if (engine != null) return
        val next = try { factory() } catch (_: RuntimeException) { unavailable(); return }
        engine = next
        cancelInit = timer.schedule(10_000) { if (engine === next && choices == null) unavailable() }
        try {
            next.open({ list, maximum ->
                if (engine === next && choices == null) {
                    cancelInit?.invoke()
                    cancelInit = null
                    if (list == null || maximum <= 0) unavailable()
                    else {
                        limit = minOf(MAX_TEXT, maximum)
                        choices = list.filter { it.installed && (it.local || allowNetwork) }
                            .distinctBy { it.id }.sortedBy { it.id }.take(512)
                        output.voices(choices.orEmpty(), limit)
                        dispatch()
                    }
                }
            }, { id, event -> if (engine === next && inFlight == id) progress(event) })
        } catch (_: RuntimeException) { unavailable() }
    }

    fun submit(request: Request) {
        if (current != null) {
            output.event(request.id, "error", "not-allowed")
            return
        }
        current = request
        if (engine == null) load() else dispatch()
    }

    private fun dispatch() {
        val request = current ?: return
        val options = choices ?: return
        if (request.text.length > limit) return finish("text-too-long")
        val choice = options.resolve(request) ?: return finish(
            if (request.voice.isEmpty()) "language-unavailable" else "voice-unavailable"
        )
        val nativeId = (++serial).toString()
        inFlight = nativeId
        watch(nativeId, 15_000)
        val binding = checkNotNull(engine)
        fun submitted(failure: String?) {
            if (failure != null && engine === binding && inFlight == nativeId) finish(failure, stop = true)
        }
        try {
            binding.speak(nativeId, request, choice, ::submitted)
        } catch (_: RuntimeException) { submitted("synthesis-failed") }
    }

    private fun watch(nativeId: String, timeout: Long) {
        cancelWatch?.invoke()
        cancelWatch = timer.schedule(timeout) {
            if (inFlight == nativeId) {
                // A dead engine may never call onError. Do not reuse that binding.
                val id = current!!.id
                close()
                output.voices(emptyList(), MAX_TEXT)
                output.event(id, "error", "synthesis-failed")
            }
        }
    }

    private fun progress(event: Progress) {
        when (event) {
            Progress.START -> if (!started) {
                started = true
                watch(inFlight!!, 180_000)
                output.event(current!!.id, "start")
            }
            Progress.DONE -> finish(null)
            Progress.STOP -> finish(if (started) "interrupted" else "canceled")
            Progress.ERROR -> finish("synthesis-failed")
            Progress.MISSING -> finish("voice-unavailable")
            Progress.NETWORK -> finish("network")
            Progress.AUDIO -> finish("audio-hardware")
        }
    }

    private fun unavailable() {
        val id = current?.id
        close()
        output.voices(emptyList(), MAX_TEXT)
        if (id != null) output.event(id, "error", "synthesis-unavailable")
    }

    private fun finish(error: String?, stop: Boolean = false) {
        val id = current?.id ?: return
        clear(stop)
        output.event(id, if (error == null) "end" else "error", error)
    }

    private fun clear(stop: Boolean) {
        val submitted = inFlight != null
        inFlight = null
        current = null
        started = false
        cancelWatch?.invoke()
        cancelWatch = null
        if (submitted && stop) runCatching { engine?.stop() }
    }

    fun cancel() = clear(true)

    fun close() {
        cancel()
        cancelInit?.invoke()
        cancelInit = null
        val old = engine
        engine = null
        choices = null
        runCatching { old?.close() }
    }
}
