package com.skydive.mobile.overlay

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlin.math.ceil

enum class VoiceSessionMode {
    SKYDIVE,
    TYPLESS
}

data class TtsVoiceOption(
    val name: String,
    val label: String,
    val localeTag: String
)

class VoiceController(
    private val context: Context,
    private val getLanguageTag: () -> String,
    private val getIdleTimeoutSeconds: () -> Int,
    private val getTtsRatePercent: () -> Int,
    private val getTtsVoiceName: () -> String,
    private val onPartialTranscript: (mode: VoiceSessionMode, text: String) -> Unit,
    private val onFinalTranscript: (mode: VoiceSessionMode, text: String) -> Unit,
    private val onSessionStateChanged: (active: Boolean, mode: VoiceSessionMode, remainingSeconds: Int?) -> Unit,
    private val onSpeechActivityChanged: (speaking: Boolean) -> Unit,
    private val onAudioLevel: (levelNorm: Float) -> Unit,
    private val onTtsSpeakingChanged: (speaking: Boolean) -> Unit,
    private val onAutoClosed: () -> Unit,
    private val onError: (String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    @Volatile
    var isSessionActive: Boolean = false
        private set

    @Volatile
    var currentMode: VoiceSessionMode = VoiceSessionMode.SKYDIVE
        private set

    private var isAgentRunning = false
    private var isUserSpeaking = false
    private var isTtsSpeaking = false
    private var idleBaseElapsedMs = 0L
    private var consecutiveFatalErrors = 0

    private val restartRunnable = Runnable {
        if (isSessionActive && !isTtsSpeaking) {
            startSinglePass()
        }
    }

    private val countdownTicker = object : Runnable {
        override fun run() {
            if (!isSessionActive) return
            val now = SystemClock.elapsedRealtime()
            val timeoutSec = getIdleTimeoutSeconds()

            val remaining = computeRemainingSeconds(
                timeoutSeconds = timeoutSec,
                nowElapsedMs = now,
                idleBaseElapsedMs = idleBaseElapsedMs,
                isPaused = isAgentRunning || isUserSpeaking || isTtsSpeaking
            )

            if (isAgentRunning || isUserSpeaking || isTtsSpeaking) {
                idleBaseElapsedMs = now
            }

            if (remaining != null && remaining <= 0) {
                stopSessionInternal(autoClosed = true)
                return
            }

            onSessionStateChanged(true, currentMode, remaining)
            mainHandler.postDelayed(this, 500L)
        }
    }

    init {
        tts = TextToSpeech(context) { status ->
            ttsReady = (status == TextToSpeech.SUCCESS)
            if (ttsReady) {
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        mainHandler.post {
                            isTtsSpeaking = true
                            onTtsSpeakingChanged(true)
                            destroyRecognizerOnly()
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        mainHandler.post { resumeAfterTts() }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        mainHandler.post { resumeAfterTts() }
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        mainHandler.post { resumeAfterTts() }
                    }
                })
            }
        }
    }

    fun startSession(mode: VoiceSessionMode = VoiceSessionMode.SKYDIVE) {
        mainHandler.post {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED
            ) {
                onError("尚未授予麥克風權限")
                return@post
            }

            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                onError("此裝置不支援系統語音辨識")
                return@post
            }

            currentMode = mode
            consecutiveFatalErrors = 0
            isSessionActive = true
            isUserSpeaking = false
            idleBaseElapsedMs = SystemClock.elapsedRealtime()

            val timeoutSec = getIdleTimeoutSeconds()
            val initialRemaining = if (timeoutSec > 0 && !isAgentRunning) timeoutSec else null
            onSessionStateChanged(true, currentMode, initialRemaining)
            onSpeechActivityChanged(false)

            mainHandler.removeCallbacks(countdownTicker)
            mainHandler.postDelayed(countdownTicker, 500L)

            if (!isTtsSpeaking) {
                startSinglePass()
            }
        }
    }

    fun setAgentRunning(running: Boolean) {
        mainHandler.post {
            val wasRunning = isAgentRunning
            isAgentRunning = running
            if (isSessionActive) {
                val now = SystemClock.elapsedRealtime()
                if (running || wasRunning) {
                    idleBaseElapsedMs = now
                }
                val timeoutSec = getIdleTimeoutSeconds()
                val rem = computeRemainingSeconds(
                    timeoutSeconds = timeoutSec,
                    nowElapsedMs = now,
                    idleBaseElapsedMs = idleBaseElapsedMs,
                    isPaused = isAgentRunning || isUserSpeaking || isTtsSpeaking
                )
                onSessionStateChanged(true, currentMode, rem)
            }
        }
    }

    fun stopListening() {
        mainHandler.post { stopSessionInternal(autoClosed = false) }
    }

    private fun resumeAfterTts() {
        isTtsSpeaking = false
        onTtsSpeakingChanged(false)
        if (isSessionActive) {
            idleBaseElapsedMs = SystemClock.elapsedRealtime()
            scheduleNextPass(250L)
        }
    }

    private fun startSinglePass() {
        if (!isSessionActive || isTtsSpeaking) return

        destroyRecognizerOnly()

        val recognizer = try {
            SpeechRecognizer.createSpeechRecognizer(context)
        } catch (e: Exception) {
            stopSessionInternal(autoClosed = false)
            onError(e.message ?: "無法啟動語音辨識")
            return
        }
        speechRecognizer = recognizer

        val languageTag = getLanguageTag()
        val passMode = currentMode

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                consecutiveFatalErrors = 0
            }

            override fun onBeginningOfSpeech() {
                isUserSpeaking = true
                idleBaseElapsedMs = SystemClock.elapsedRealtime()
                onSpeechActivityChanged(true)
            }

            override fun onRmsChanged(rmsdB: Float) {
                // Normalize Android rmsdB (~ -2..12 dB) into 0..1 for Orb waveform bars
                val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                onAudioLevel(norm)
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                isUserSpeaking = false
                idleBaseElapsedMs = SystemClock.elapsedRealtime()
                onSpeechActivityChanged(false)
                onAudioLevel(0f)
            }

            override fun onError(error: Int) {
                isUserSpeaking = false
                onSpeechActivityChanged(false)
                onAudioLevel(0f)
                if (!isSessionActive) return

                val now = SystemClock.elapsedRealtime()
                val timeoutSec = getIdleTimeoutSeconds()
                val remaining = computeRemainingSeconds(
                    timeoutSeconds = timeoutSec,
                    nowElapsedMs = now,
                    idleBaseElapsedMs = idleBaseElapsedMs,
                    isPaused = isAgentRunning || isTtsSpeaking
                )
                if (remaining != null && remaining <= 0) {
                    stopSessionInternal(autoClosed = true)
                    return
                }

                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                    SpeechRecognizer.ERROR_CLIENT -> scheduleNextPass(260L)

                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> scheduleNextPass(600L)

                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        stopSessionInternal(autoClosed = false)
                        onError("缺少麥克風權限")
                    }

                    else -> {
                        consecutiveFatalErrors++
                        if (consecutiveFatalErrors <= 2) {
                            scheduleNextPass(700L)
                        } else {
                            stopSessionInternal(autoClosed = false)
                            onError("語音辨識中斷 ($error)")
                        }
                    }
                }
            }

            override fun onResults(results: Bundle?) {
                isUserSpeaking = false
                onSpeechActivityChanged(false)
                onAudioLevel(0f)
                if (!isSessionActive) return

                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val best = matches?.firstOrNull()?.trim()
                if (!best.isNullOrEmpty()) {
                    idleBaseElapsedMs = SystemClock.elapsedRealtime()
                    consecutiveFatalErrors = 0
                    onFinalTranscript(passMode, best)
                }

                // Stay armed across utterances until idle timeout or manual stop
                if (isSessionActive && !isTtsSpeaking) {
                    scheduleNextPass(380L)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val partial = matches?.firstOrNull()?.trim()
                if (!partial.isNullOrEmpty()) {
                    idleBaseElapsedMs = SystemClock.elapsedRealtime()
                    onPartialTranscript(passMode, partial)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1600L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1300L)
        }

        try {
            recognizer.startListening(intent)
        } catch (e: Exception) {
            consecutiveFatalErrors++
            if (consecutiveFatalErrors <= 2 && isSessionActive) {
                scheduleNextPass(600L)
            } else {
                stopSessionInternal(autoClosed = false)
                onError(e.message ?: "啟動語音失敗")
            }
        }
    }

    private fun scheduleNextPass(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        if (isSessionActive && !isTtsSpeaking) {
            mainHandler.postDelayed(restartRunnable, delayMs)
        }
    }

    private fun destroyRecognizerOnly() {
        mainHandler.removeCallbacks(restartRunnable)
        runCatching { speechRecognizer?.cancel() }
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
    }

    private fun stopSessionInternal(autoClosed: Boolean) {
        val wasActive = isSessionActive
        isSessionActive = false
        isUserSpeaking = false
        mainHandler.removeCallbacks(countdownTicker)
        destroyRecognizerOnly()
        onSpeechActivityChanged(false)
        onAudioLevel(0f)
        onSessionStateChanged(false, currentMode, null)
        if (wasActive && autoClosed) {
            onAutoClosed()
        }
    }

    fun speak(text: String, languageTag: String) {
        val clean = sanitizeForTts(text)
        if (!ttsReady || clean.isBlank()) return
        mainHandler.post {
            runCatching {
                val engine = tts ?: return@runCatching
                val rate = (1.0f + getTtsRatePercent() / 100f).coerceIn(0.65f, 1.5f)
                engine.setSpeechRate(rate)

                val preferredName = getTtsVoiceName().trim()
                val voices = runCatching { engine.voices }.getOrNull().orEmpty()
                val chosenVoice = if (preferredName.isNotEmpty()) {
                    voices.firstOrNull { it.name == preferredName }
                } else {
                    pickBestCantoneseOrLocaleVoice(voices, languageTag)
                }

                if (chosenVoice != null) {
                    engine.voice = chosenVoice
                } else {
                    engine.language = Locale.forLanguageTag(languageTag)
                }
                engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "skydive_tts")
            }
        }
    }

    fun stopSpeaking() {
        mainHandler.post {
            runCatching { tts?.stop() }
            if (isTtsSpeaking) {
                resumeAfterTts()
            }
        }
    }

    fun release() {
        mainHandler.post {
            stopSessionInternal(autoClosed = false)
            runCatching { tts?.stop() }
            runCatching { tts?.shutdown() }
            tts = null
        }
    }

    companion object {
        private val codeBlockRegex = Regex("```[\\s\\S]*?```")
        private val inlineCodeRegex = Regex("`([^`]+)`")
        private val mdLinkRegex = Regex("\\[([^\\]]+)]\\([^)]+\\)")
        private val urlRegex = Regex("https?://\\S+")
        private val mdSymbolsRegex = Regex("[*_#~>|]+")
        private val multiSpaceRegex = Regex("\\s+")

        /**
         * Strips Markdown, URLs, and code blocks so Cantonese/English TTS sounds natural (UR FR-08).
         */
        fun sanitizeForTts(raw: String): String {
            var s = raw
            s = codeBlockRegex.replace(s, " ")
            s = inlineCodeRegex.replace(s, "$1")
            s = mdLinkRegex.replace(s, "$1")
            s = urlRegex.replace(s, " ")
            s = mdSymbolsRegex.replace(s, " ")
            s = multiSpaceRegex.replace(s, " ").trim()
            return s.take(260)
        }

        fun pickBestCantoneseOrLocaleVoice(
            voices: Collection<android.speech.tts.Voice>,
            languageTag: String
        ): android.speech.tts.Voice? {
            if (voices.isEmpty()) return null
            val tagLower = languageTag.lowercase()
            val matching = voices.filter { v ->
                val vt = v.locale.toLanguageTag().lowercase()
                when {
                    tagLower.startsWith("zh-hk") || tagLower.startsWith("yue") ->
                        vt.contains("hk") || vt.startsWith("yue")
                    tagLower.startsWith("zh-tw") -> vt.contains("tw")
                    tagLower.startsWith("zh-cn") -> vt.contains("cn")
                    else -> vt.startsWith(tagLower.substringBefore('-'))
                }
            }
            // Prefer high-quality / neural / local voices
            return matching.sortedWith(
                compareByDescending<android.speech.tts.Voice> { it.quality }
                    .thenBy { it.latency }
            ).firstOrNull()
        }

        fun listRecommendedVoices(context: Context, onReady: (List<TtsVoiceOption>) -> Unit) {
            var tempTts: TextToSpeech? = null
            tempTts = TextToSpeech(context) { status ->
                val list = if (status == TextToSpeech.SUCCESS) {
                    val voices = runCatching { tempTts?.voices }.getOrNull().orEmpty()
                    voices
                        .filter { v ->
                            val t = v.locale.toLanguageTag().lowercase()
                            t.contains("hk") || t.startsWith("yue") || t.contains("tw") ||
                                t.contains("cn") || t.startsWith("en-us") || t.startsWith("en-gb")
                        }
                        .sortedWith(
                            compareBy<android.speech.tts.Voice> { v ->
                                val t = v.locale.toLanguageTag().lowercase()
                                when {
                                    t.contains("hk") || t.startsWith("yue") -> 0
                                    t.contains("tw") -> 1
                                    t.startsWith("en") -> 2
                                    else -> 3
                                }
                            }.thenByDescending { it.quality }
                        )
                        .take(12)
                        .map { v ->
                            val tag = v.locale.toLanguageTag()
                            val shortId = v.name.substringAfterLast('-').take(12)
                            TtsVoiceOption(
                                name = v.name,
                                label = "$tag · $shortId",
                                localeTag = tag
                            )
                        }
                } else {
                    emptyList()
                }
                onReady(list)
                runCatching { tempTts?.shutdown() }
            }
        }

        fun computeRemainingSeconds(
            timeoutSeconds: Int,
            nowElapsedMs: Long,
            idleBaseElapsedMs: Long,
            isPaused: Boolean
        ): Int? {
            if (timeoutSeconds <= 0 || isPaused) return null
            val elapsedMs = (nowElapsedMs - idleBaseElapsedMs).coerceAtLeast(0L)
            val remainingMs = (timeoutSeconds * 1000L) - elapsedMs
            if (remainingMs <= 0L) return 0
            return ceil(remainingMs / 1000.0).toInt()
        }
    }
}
