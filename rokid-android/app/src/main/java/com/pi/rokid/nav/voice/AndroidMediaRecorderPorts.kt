package com.pi.rokid.nav.voice

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * 一般 Android 錄音 + TTS。接入 Rokid 時請改為 SDK 的採集與播報，並保留 [VoiceNavPorts]。
 */
class AndroidMediaRecorderPorts(
    private val context: Context,
) : VoiceNavPorts {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null

    private fun ttsEngine(): TextToSpeech {
        var engine = tts
        if (engine == null) {
            engine = TextToSpeech(context) { }
            tts = engine
        }
        return engine
    }

    override suspend fun recordChunkSeconds(seconds: Float): ByteArray = withContext(Dispatchers.IO) {
        val out = File.createTempFile("rokid_nav_", ".m4a", context.cacheDir)
        out.deleteOnExit()
        val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        try {
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            recorder.setOutputFile(out.absolutePath)
            recorder.prepare()
            recorder.start()
            kotlinx.coroutines.delay((seconds * 1000).toLong())
            recorder.stop()
        } finally {
            recorder.release()
        }
        out.readBytes()
    }

    override fun speak(text: String) {
        mainHandler.post {
            val engine = ttsEngine()
            engine.language = Locale.TAIWAN
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "pi_nav")
        }
    }
}
