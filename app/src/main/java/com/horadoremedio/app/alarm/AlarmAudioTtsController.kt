package com.horadoremedio.app.alarm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID
import kotlin.math.ceil

/**
 * Coordinates alarm chime (USAGE_ALARM), vibration, and optional pt-BR TextToSpeech
 * routed to USAGE_ALARM + CONTENT_TYPE_SPEECH in a non-overlapping loop:
 * chime (4s) -> pause -> speak -> wait (3s) -> repeat.
 * Enforces a safe minimum alarm volume while ringing and restores it when stopped.
 */
class AlarmAudioTtsController(private val context: Context) {

    private val handler = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    private var mediaPlayer: MediaPlayer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var isRunning = false
    private var isSingleSpeak = false
    private var onSingleSpeakFinished: (() -> Unit)? = null
    private var ttsEnabled = true
    private var speechText = ""
    private var savedAlarmVolume: Int? = null

    private val alarmAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val speechAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    fun start(text: String, enableTts: Boolean) {
        stop()
        isRunning = true
        isSingleSpeak = false
        onSingleSpeakFinished = null
        speechText = text
        ttsEnabled = enableTts
        enforceSafeAlarmVolume()
        startVibration()

        if (ttsEnabled && speechText.isNotBlank()) {
            initTtsIfNeeded()
        }
        playChimePhase()
    }

    fun speakOnce(text: String, onFinished: () -> Unit = {}) {
        stop()
        if (text.isBlank()) {
            onFinished()
            return
        }
        isRunning = true
        isSingleSpeak = true
        speechText = text
        ttsEnabled = true
        onSingleSpeakFinished = onFinished
        enforceSafeAlarmVolume()
        initTtsIfNeeded()
        handler.postDelayed({
            if (isSingleSpeak) finishSingleSpeak()
        }, 20_000L)
    }

    fun updateAnnouncement(text: String, enableTts: Boolean) {
        speechText = text
        ttsEnabled = enableTts
        if (ttsEnabled && tts == null && isRunning && text.isNotBlank()) {
            initTtsIfNeeded()
        }
    }

    fun speakNow() {
        if (!isRunning || !ttsEnabled || speechText.isBlank()) return
        handler.removeCallbacksAndMessages(null)
        pauseChime()
        if (ttsReady) {
            speakCurrentText()
        } else {
            initTtsIfNeeded()
            handler.postDelayed({ if (isRunning) speakCurrentText() }, 1_200L)
        }
    }

    fun stop() {
        isRunning = false
        isSingleSpeak = false
        onSingleSpeakFinished = null
        handler.removeCallbacksAndMessages(null)
        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null
        runCatching { vibrator?.cancel() }
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        ttsReady = false
        restoreAlarmVolume()
    }

    private fun finishSingleSpeak() {
        val cb = onSingleSpeakFinished
        onSingleSpeakFinished = null
        isSingleSpeak = false
        stop()
        cb?.invoke()
    }

    private fun initTtsIfNeeded() {
        if (tts != null) return
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val engine = tts ?: return@TextToSpeech
                val ptBr = Locale("pt", "BR")
                val res = engine.setLanguage(ptBr)
                if (res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED) {
                    engine.setAudioAttributes(speechAttributes)
                    engine.setSpeechRate(0.92f)
                    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) {
                            if (isSingleSpeak) {
                                handler.post { finishSingleSpeak() }
                            } else {
                                handler.postDelayed({
                                    if (isRunning) playChimePhase()
                                }, 3_000L)
                            }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            if (isSingleSpeak) {
                                handler.post { finishSingleSpeak() }
                            } else {
                                handler.postDelayed({
                                    if (isRunning) playChimePhase()
                                }, 3_000L)
                            }
                        }
                    })
                    ttsReady = true
                    if (isRunning && isSingleSpeak) {
                        handler.post {
                            if (isRunning && isSingleSpeak) speakCurrentText()
                        }
                    }
                } else {
                    ttsReady = false
                    if (isSingleSpeak) {
                        handler.post { finishSingleSpeak() }
                    }
                }
            } else if (isSingleSpeak) {
                handler.post { finishSingleSpeak() }
            }
        }
    }

    private fun playChimePhase() {
        if (!isRunning) return
        ensureMediaPlayerStarted()
        val chimeMs = if (ttsEnabled && speechText.isNotBlank()) 4_000L else 6_000L
        handler.postDelayed({
            if (!isRunning) return@postDelayed
            if (ttsEnabled && ttsReady && speechText.isNotBlank()) {
                pauseChime()
                speakCurrentText()
            } else {
                playChimePhase()
            }
        }, chimeMs)
    }

    private fun speakCurrentText() {
        if (!isRunning || !ttsReady || speechText.isBlank()) {
            if (isSingleSpeak) {
                finishSingleSpeak()
            } else {
                playChimePhase()
            }
            return
        }
        val utteranceId = UUID.randomUUID().toString()
        val started = tts?.speak(speechText, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        if (started != TextToSpeech.SUCCESS) {
            if (isSingleSpeak) {
                finishSingleSpeak()
            } else {
                handler.postDelayed({ if (isRunning) playChimePhase() }, 2_000L)
            }
        }
    }

    private fun ensureMediaPlayerStarted() {
        val current = mediaPlayer
        if (current != null) {
            runCatching { if (!current.isPlaying) current.start() }
            return
        }
        val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: return
        runCatching {
            val mp = MediaPlayer().apply {
                setAudioAttributes(alarmAttributes)
                setDataSource(context, alarmUri)
                isLooping = true
                prepare()
                start()
            }
            mediaPlayer = mp
        }
    }

    private fun pauseChime() {
        runCatching {
            if (mediaPlayer?.isPlaying == true) {
                mediaPlayer?.pause()
            }
        }
    }

    private fun startVibration() {
        val pattern = longArrayOf(0L, 800L, 500L, 800L, 1200L)
        runCatching {
            vibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
        }
    }

    private fun enforceSafeAlarmVolume() {
        runCatching {
            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            val currentVol = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
            val minSafe = ceil(maxVol * 0.7).toInt().coerceAtLeast(1)
            if (currentVol < minSafe) {
                savedAlarmVolume = currentVol
                audioManager.setStreamVolume(AudioManager.STREAM_ALARM, minSafe, 0)
            }
        }
    }

    private fun restoreAlarmVolume() {
        val saved = savedAlarmVolume ?: return
        savedAlarmVolume = null
        runCatching {
            audioManager.setStreamVolume(AudioManager.STREAM_ALARM, saved, 0)
        }
    }
}
