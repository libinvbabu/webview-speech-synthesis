package dev.webview.speech

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Base64
import java.util.UUID

internal class AndroidEngine(private val context: Context, private val main: Handler) : Engine {
    private var client: TextToSpeech? = null
    private val voices = mutableMapOf<String, Voice>()
    private val prefix = UUID.randomUUID().toString() + ":"

    override fun open(ready: (List<Choice>?, Int) -> Unit, progress: (String, Progress) -> Unit) {
        client = TextToSpeech(context) { status ->
            // Some services fail even before the constructor returns.
            main.post {
                val tts = client ?: return@post
                val available = runCatching {
                    check(status == TextToSpeech.SUCCESS)
                    check(tts.setOnUtteranceProgressListener(Listener(main, prefix, progress)) == TextToSpeech.SUCCESS)
                    val default = tts.defaultVoice
                    tts.voices?.mapNotNull { voice ->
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
                }.getOrNull()
                ready(available, TextToSpeech.getMaxSpeechInputLength())
            }
        }
    }

    override fun speak(nativeId: String, request: Request, choice: Choice): String? {
        val tts = client ?: return "synthesis-unavailable"
        val voice = voices[choice.id] ?: return "voice-unavailable"
        // setVoice selects both the language and the voice. A subsequent setLanguage
        // could silently switch to a network or otherwise unrelated default.
        if (tts.isLanguageAvailable(voice.locale) < TextToSpeech.LANG_AVAILABLE) return "language-unavailable"
        if (tts.setVoice(voice) != TextToSpeech.SUCCESS || tts.voice != voice) return "voice-unavailable"
        if (tts.setSpeechRate(request.rate) != TextToSpeech.SUCCESS ||
            tts.setPitch(request.pitch) != TextToSpeech.SUCCESS) return "invalid-argument"
        val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, request.volume) }
        return if (tts.speak(request.text, TextToSpeech.QUEUE_ADD, params, prefix + nativeId) == TextToSpeech.SUCCESS)
            null else "synthesis-failed"
    }

    override fun stop() { client?.stop() }

    override fun close() {
        val old = client
        client = null
        voices.clear()
        old?.shutdown()
    }

    private class Listener(
        private val main: Handler,
        private val prefix: String,
        private val progress: (String, Progress) -> Unit
    ) : UtteranceProgressListener() {
        private fun send(id: String?, type: Progress) {
            if (id != null && id.startsWith(prefix)) main.post { progress(id.removePrefix(prefix), type) }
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
