package app.morningroutine.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import app.morningroutine.data.Store
import app.morningroutine.sound.Tones
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale
import java.util.UUID

/** One line of the bundled sentence library. */
data class Line(val step: String, val kind: String, val lang: String, val index: Int, val text: String) {
    val key get() = "$step.$kind.$lang.$index"
    val assetPath get() = "voice/audio/$lang/$step.$kind.$index.mp3"
}

object Kinds {
    const val REMINDER = "reminder"
    const val CHECKBACK = "checkback"
    const val NOTYET = "notyet"
    const val WELLDONE = "welldone"
}

val VOICE_LANGUAGES = listOf("en", "de", "gsw", "el")

/** Loads the sentence library and plays lines: bundled audio first, text-to-speech as fallback. */
class Voice(private val ctx: Context) {

    private val store = Store.get(ctx)
    private val lines: List<Line> = loadLines(ctx)
    private val assetSet: Set<String> = listAssets(ctx)
    private val mutex = Mutex()
    private var tts: TextToSpeech? = null
    private var ttsReady = CompletableDeferred<Boolean>()
    private val pending = mutableMapOf<String, CompletableDeferred<Unit>>()

    val attrs: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    init {
        tts = TextToSpeech(ctx) { status -> ttsReady.complete(status == TextToSpeech.SUCCESS) }.apply {
            setAudioAttributes(attrs)
            setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { id?.let { pending.remove(it)?.complete(Unit) } }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { id?.let { pending.remove(it)?.complete(Unit) } }
            })
        }
    }

    fun hasLines(step: String, kind: String) = lines.any { it.step == step && it.kind == kind }

    fun audioCount(): Int = lines.count { it.assetPath in assetSet }
    fun lineCount(): Int = lines.size

    /** Choose a line for [step]/[kind] in one of the selected languages, avoiding recent repeats. */
    fun pick(step: String, kind: String, langOverride: String? = null): Line? {
        val s = store.settings.value
        val langs = (langOverride?.let { listOf(it) } ?: s.voiceLanguages.toList()).ifEmpty { listOf("de") }
        val lang = if (s.mixLanguages || langs.size == 1) langs.random() else langs.first()
        var candidates = lines.filter { it.step == step && it.kind == kind && it.lang == lang }
        if (candidates.isEmpty()) candidates = lines.filter { it.step == step && it.kind == kind && it.lang in langs }
        if (candidates.isEmpty()) return null
        val recent = store.recentLines()
        val fresh = candidates.filter { it.key !in recent }
        val chosen = (fresh.ifEmpty {
            // Everything was used recently: forget this group's history and start over.
            recent.removeAll { k -> candidates.any { it.key == k } }
            candidates
        }).random()
        recent += chosen.key
        store.saveRecentLines(recent)
        return chosen
    }

    /** Chime, then a line. Suspends until playback ends. */
    suspend fun say(step: String, kind: String, chime: Boolean = true, fallbackText: String? = null) {
        mutex.withLock {
            if (chime) Tones.chime()
            val line = pick(step, kind)
            when {
                line != null -> play(line)
                !fallbackText.isNullOrBlank() -> speakTts(fallbackText, primaryLocale())
            }
        }
    }

    suspend fun preview(line: Line) = mutex.withLock { play(line) }

    fun linesFor(step: String, kind: String, lang: String) =
        lines.filter { it.step == step && it.kind == kind && it.lang == lang }

    private suspend fun play(line: Line) {
        if (line.assetPath in assetSet && playAsset(line.assetPath)) return
        // Text-to-speech fallback. Swiss German text read by a Standard German voice sounds odd,
        // so for gsw we read the matching Standard German line instead.
        if (line.lang == "gsw") {
            val de = lines.firstOrNull { it.step == line.step && it.kind == line.kind && it.lang == "de" && it.index == line.index }
            speakTts(de?.text ?: line.text, Locale.forLanguageTag("de-CH"))
        } else speakTts(line.text, localeFor(line.lang))
    }

    private suspend fun playAsset(path: String): Boolean {
        val done = CompletableDeferred<Unit>()
        val mp = MediaPlayer()
        return try {
            ctx.assets.openFd(path).use { fd -> mp.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length) }
            mp.setAudioAttributes(attrs)
            mp.setOnCompletionListener { done.complete(Unit) }
            mp.setOnErrorListener { _, _, _ -> done.complete(Unit); true }
            mp.prepare()
            mp.start()
            withTimeoutOrNull(30_000) { done.await() }
            true
        } catch (e: Exception) {
            false
        } finally {
            mp.release()
        }
    }

    private suspend fun speakTts(text: String, locale: Locale) {
        val ready = withTimeoutOrNull(5_000) { ttsReady.await() } ?: false
        val t = tts ?: return
        if (!ready) return
        val result = t.setLanguage(locale)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            t.setLanguage(Locale.GERMAN)
        }
        t.setSpeechRate(0.92f)
        val id = UUID.randomUUID().toString()
        val done = CompletableDeferred<Unit>()
        pending[id] = done
        t.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        withTimeoutOrNull(30_000) { done.await() }
    }

    private fun primaryLocale() = localeFor(store.settings.value.voiceLanguages.firstOrNull() ?: "de")

    fun stop() {
        tts?.stop()
    }

    fun shutdown() {
        tts?.shutdown()
        tts = null
    }

    companion object {
        fun localeFor(lang: String): Locale = when (lang) {
            "en" -> Locale.UK
            "de" -> Locale.GERMANY
            "gsw" -> Locale.forLanguageTag("de-CH")
            "el" -> Locale.forLanguageTag("el-GR")
            else -> Locale.getDefault()
        }

        fun loadLines(ctx: Context): List<Line> {
            val text = ctx.assets.open("voice/lines.json").bufferedReader().use { it.readText() }
            return parseLines(text)
        }

        fun parseLines(text: String): List<Line> {
            val root = Json.parseToJsonElement(text) as JsonObject
            val out = mutableListOf<Line>()
            for ((step, kinds) in root) {
                if (step.startsWith("_") || kinds !is JsonObject) continue
                for ((kind, langs) in kinds) {
                    if (langs !is JsonObject) continue
                    for ((lang, arr) in langs) {
                        if (arr !is JsonArray) continue
                        arr.forEachIndexed { i, el -> out += Line(step, kind, lang, i + 1, el.jsonPrimitive.content) }
                    }
                }
            }
            return out
        }

        private fun listAssets(ctx: Context): Set<String> {
            val out = mutableSetOf<String>()
            for (lang in VOICE_LANGUAGES) {
                val files = runCatching { ctx.assets.list("voice/audio/$lang") }.getOrNull() ?: continue
                files.forEach { out += "voice/audio/$lang/$it" }
            }
            return out
        }
    }
}
