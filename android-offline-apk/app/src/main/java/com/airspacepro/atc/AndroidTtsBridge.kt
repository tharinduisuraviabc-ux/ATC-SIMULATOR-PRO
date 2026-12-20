package com.airspacepro.atc

import android.os.Bundle
import android.os.Handler
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.webkit.JavascriptInterface
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Offline Android Text-to-Speech bridge exposed to the simulation engine as
 * `window.AndroidOfflineTts`. All voice queries and synthesis stay 100% local
 * when offline voices are installed on the device.
 */
class AndroidTtsBridge(
    private val mainHandler: Handler,
    private val ttsProvider: () -> TextToSpeech?,
    private val isReadyProvider: () -> Boolean,
    private val dispatchEvent: (eventType: String, utteranceId: String?) -> Unit,
    private val onActiveUtteranceChanged: (utteranceId: String?, isTest: Boolean) -> Unit,
    private val onStopTestOnly: (testUttId: String?) -> Unit
) {

    @JavascriptInterface
    fun isAvailable(): Boolean = isReadyProvider() && ttsProvider() != null

    @JavascriptInterface
    fun getVoicesJson(): String {
        val arr = JSONArray()
        val tts = ttsProvider()
        if (!isReadyProvider() || tts == null) return arr.toString()

        try {
            val voiceSet = tts.voices ?: return arr.toString()
            val sorted = voiceSet.filterNotNull().sortedWith(
                compareByDescending<Voice> { !it.isNetworkConnectionRequired }
                    .thenByDescending { it.quality }
                    .thenBy { it.name.orEmpty() }
            )

            for (v in sorted) {
                val rawName = v.name.orEmpty()
                val loc = v.locale
                val langTag = normalizeTtsLangTag(loc, rawName)
                if (langTag.isEmpty()) continue

                val installed = isVoiceInstalled(v)
                val langAvail = checkVoiceLangAvailability(tts, v)

                val obj = JSONObject().apply {
                    put("name", rawName.ifEmpty { langTag })
                    put("lang", langTag)
                    put("rawLang", loc?.toLanguageTag() ?: langTag)
                    put("languageName", loc?.getDisplayLanguage(Locale.ENGLISH).orEmpty())
                    put("localeName", loc?.getDisplayName(Locale.ENGLISH).orEmpty())
                    put("country", loc?.country.orEmpty())
                    put("voiceURI", rawName.ifEmpty { langTag })
                    put("localService", !v.isNetworkConnectionRequired)
                    put("quality", v.quality)
                    put("latency", v.latency)
                    put("installed", installed)
                    put("langAvailable", langAvail)
                    put("available", installed)

                    val featArr = JSONArray()
                    v.features?.forEach { f -> featArr.put(f) }
                    put("features", featArr)
                }
                arr.put(obj)
            }
        } catch (_: Exception) {
            // Return whatever valid voices were gathered safely
        }
        return arr.toString()
    }

    @JavascriptInterface
    fun getVoiceDiagnosticsJson(): String {
        val diag = JSONObject()
        val tts = ttsProvider()
        try {
            diag.put("ttsReady", isReadyProvider() && tts != null)
            if (tts != null) {
                diag.put("defaultEngine", tts.defaultEngine.orEmpty())
                val enginesArr = JSONArray()
                tts.engines?.filterNotNull()?.forEach { info ->
                    enginesArr.put(
                        JSONObject().apply {
                            put("name", info.name.orEmpty())
                            put("label", info.label.orEmpty())
                        }
                    )
                }
                diag.put("engines", enginesArr)
                diag.put("rawVoiceCount", tts.voices?.size ?: 0)
            }
        } catch (_: Exception) {
            // Keep diagnostics non-fatal
        }
        return diag.toString()
    }

    @JavascriptInterface
    fun isPitchSupported(voiceName: String?): Boolean {
        val tts = ttsProvider()
        if (!isReadyProvider() || tts == null) return false
        try {
            if (!voiceName.isNullOrEmpty()) {
                val match = tts.voices?.firstOrNull { it != null && voiceName == it.name }
                if (match != null) return !match.isNetworkConnectionRequired
            }
        } catch (_: Exception) {
            // Default true when engine cannot expose per-voice network flags
        }
        return true
    }

    @JavascriptInterface
    fun speak(
        utteranceId: String?,
        text: String?,
        voiceName: String?,
        langTag: String?,
        pitch: Float,
        rate: Float,
        isTest: Boolean
    ): Boolean {
        if (!isReadyProvider() || ttsProvider() == null || text.isNullOrBlank()) {
            dispatchEvent("error", utteranceId)
            return false
        }

        mainHandler.post {
            val tts = ttsProvider()
            if (!isReadyProvider() || tts == null) {
                dispatchEvent("error", utteranceId)
                return@post
            }

            try {
                var selectedVoice: Voice? = null
                if (!voiceName.isNullOrEmpty()) {
                    val voices = tts.voices
                    selectedVoice = voices?.firstOrNull { it != null && voiceName == it.name }
                        ?: voices?.firstOrNull { it != null && it.name != null && voiceName.equals(it.name, ignoreCase = true) }
                }

                val voiceApplied = selectedVoice != null && tts.setVoice(selectedVoice) == TextToSpeech.SUCCESS
                if (!voiceApplied && !langTag.isNullOrEmpty()) {
                    tts.language = Locale.forLanguageTag(langTag)
                }

                tts.setPitch(pitch.coerceIn(0.1f, 2.0f))
                tts.setSpeechRate(rate.coerceIn(0.35f, 2.5f))

                onActiveUtteranceChanged(utteranceId, isTest)

                val params = Bundle().apply {
                    putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
                }
                val rc = tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
                if (rc != TextToSpeech.SUCCESS) {
                    onActiveUtteranceChanged(null, isTest)
                    dispatchEvent("error", utteranceId)
                }
            } catch (_: Exception) {
                onActiveUtteranceChanged(null, isTest)
                dispatchEvent("error", utteranceId)
            }
        }
        return true
    }

    @JavascriptInterface
    fun stop() {
        mainHandler.post {
            onActiveUtteranceChanged(null, false)
            onStopTestOnly(null)
            try {
                ttsProvider()?.stop()
            } catch (_: Exception) {
            }
        }
    }

    @JavascriptInterface
    fun stopTestOnly(testUttId: String?) {
        mainHandler.post { onStopTestOnly(testUttId) }
    }

    private fun canonicalizePrimaryLangSubtag(code: String?): String {
        val lower = code?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return when (lower) {
            "in", "ind" -> "id"
            "eng" -> "en"
            "zsm", "msa", "may" -> "ms"
            "sin" -> "si"
            else -> lower
        }
    }

    private fun normalizeTtsLangTag(loc: Locale?, voiceName: String?): String {
        var tag = ""
        if (loc != null) {
            val rawTag = loc.toLanguageTag()
            tag = if (rawTag.isNullOrEmpty() || rawTag.equals("und", ignoreCase = true)) {
                val lang = loc.language.orEmpty()
                val country = loc.country.orEmpty()
                if (country.isEmpty()) lang else "$lang-$country"
            } else {
                rawTag
            }
        }
        tag = tag.replace('_', '-').trim()

        if ((tag.isEmpty() || tag.equals("und", ignoreCase = true) || tag.equals("mul", ignoreCase = true)) &&
            !voiceName.isNullOrEmpty()
        ) {
            val parts = voiceName.replace('_', '-').trim().split("-")
            tag = when {
                parts.size >= 2 && parts[0].length in 2..3 && parts[1].length == 2 ->
                    "${canonicalizePrimaryLangSubtag(parts[0])}-${parts[1].uppercase(Locale.ROOT)}"
                parts.isNotEmpty() && parts[0].length in 2..3 ->
                    canonicalizePrimaryLangSubtag(parts[0])
                else -> tag
            }
        }

        if (tag.isNotEmpty()) {
            val parts = tag.split("-").filter { it.isNotEmpty() }.toMutableList()
            if (parts.isNotEmpty()) {
                parts[0] = canonicalizePrimaryLangSubtag(parts[0])
                tag = parts.mapIndexed { idx, part ->
                    when {
                        idx == 0 -> part.lowercase(Locale.ROOT)
                        part.length == 2 && part.all { it.isLetter() } -> part.uppercase(Locale.ROOT)
                        else -> part
                    }
                }.joinToString("-")
            }
        }
        return tag
    }

    private fun isVoiceInstalled(v: Voice): Boolean {
        return try {
            val features = v.features
            features == null || !features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
        } catch (_: Exception) {
            true
        }
    }

    private fun checkVoiceLangAvailability(tts: TextToSpeech, v: Voice): Int {
        val loc = v.locale ?: return TextToSpeech.LANG_NOT_SUPPORTED
        return try {
            tts.isLanguageAvailable(loc)
        } catch (_: Exception) {
            TextToSpeech.LANG_AVAILABLE
        }
    }
}
