package com.pi.rokid.nav.voice

/**
 * 由 Rokid Glass SDK 或 Android 錄音／TTS 實作。
 * 眼鏡端若有自己的語音管線，只須接這三個介面即可沿用 [VoiceNavSession] 狀態機。
 */
interface VoiceNavPorts {
    /** 錄製一段音訊（例如 4 秒），回傳原始位元組（建議 m4a／wav，與後端 /transcribe 相容） */
    suspend fun recordChunkSeconds(seconds: Float): ByteArray

    /** 若由裝置端辨識，可略過後端；預設走 null 表示使用伺服器 /transcribe */
    suspend fun transcribeLocal(audio: ByteArray): String? = null

    fun speak(text: String)
    fun speakDone(callback: () -> Unit) {
        callback()
    }
}
