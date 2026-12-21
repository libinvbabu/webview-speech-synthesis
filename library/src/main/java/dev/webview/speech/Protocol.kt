package dev.webview.speech

import android.util.JsonReader
import android.util.JsonToken
import java.io.StringReader
import java.util.Locale

private val documentId = Regex("[0-9a-f]{32}")
private val utteranceId = Regex("[1-9][0-9]{0,14}")
private val voiceId = Regex("urn:android-tts:[A-Za-z0-9_-]{1,752}")

/** Strict, flat messages. Reject duplicate keys and nested structures before descent. */
internal class Message private constructor(private val fields: Map<String, Any>) {
    val doc = fields["doc"] as String
    val op = fields["op"] as String
    val token = fields["token"] as? String
    val id = fields["id"] as? String

    fun request(): Request? {
        val text = fields["text"] as? String ?: return null
        val lang = fields["lang"] as? String ?: return null
        val voice = fields["voice"] as? String ?: return null
        if (lang.length > 64 || voice.length > 768 || (voice.isNotEmpty() && !voiceId.matches(voice))) return null
        if (lang.isNotEmpty() && runCatching {
                Locale.Builder().setLanguageTag(lang).build().language.isNotEmpty()
            }.getOrDefault(false).not()) return null
        fun number(name: String, min: Double, max: Double) =
            (fields[name] as? Double)?.takeIf { it in min..max }?.toFloat()
        return Request(id ?: return null, text, lang, voice,
            number("rate", 0.1, 10.0) ?: return null,
            number("pitch", 0.01, 2.0) ?: return null,
            number("volume", 0.0, 1.0) ?: return null)
    }

    companion object {
        private val base = setOf("v", "op", "doc")
        private val session = base + "token"
        private val speak = session + setOf("id", "text", "lang", "voice", "rate", "pitch", "volume")

        fun parse(data: String): Message? {
            if (data.length !in 2..32768) return null
            val fields = mutableMapOf<String, Any>()
            try {
                JsonReader(StringReader(data)).use { reader ->
                    reader.beginObject()
                    while (reader.hasNext()) {
                        val key = reader.nextName()
                        if (key !in speak || key in fields) return null
                        fields[key] = when (reader.peek()) {
                            JsonToken.STRING -> reader.nextString()
                            JsonToken.NUMBER -> reader.nextDouble().also { if (!it.isFinite()) return null }
                            else -> return null
                        }
                    }
                    reader.endObject()
                    if (reader.peek() != JsonToken.END_DOCUMENT) return null
                }
            } catch (_: Exception) { return null }
            if (fields["v"] != 1.0 || !documentId.matches(fields["doc"] as? String ?: "")) return null
            val expected = when (fields["op"]) {
                "hello" -> base
                "cancel", "leave" -> session
                "speak" -> if (utteranceId.matches(fields["id"] as? String ?: "")) speak else return null
                else -> return null
            }
            return if (fields.keys == expected) Message(fields) else null
        }
    }
}
