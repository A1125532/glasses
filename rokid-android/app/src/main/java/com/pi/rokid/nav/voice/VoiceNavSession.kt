package com.pi.rokid.nav.voice

import com.pi.rokid.nav.api.AiRequest
import com.pi.rokid.nav.api.PiNavApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * 眼鏡語音導航狀態機：WAIT_START → WAIT_DESTINATION → NAVIGATING（與原 Python 眼鏡客戶端相同流程）。
 */
class VoiceNavSession(
    private val api: PiNavApi,
    private val ports: VoiceNavPorts,
) {
    enum class State { WAIT_START, WAIT_DESTINATION, NAVIGATING }

    private var state = State.WAIT_START
    private var currentDestination: String? = null

    private fun clean(s: String) = s.replace("！", "").replace("!", "").replace("。", "").replace(".", "").trim()

    private suspend fun transcribe(audio: ByteArray): String {
        ports.transcribeLocal(audio)?.let { return it }
        val body = audio.toRequestBody("audio/mp4".toMediaTypeOrNull())
        val part = MultipartBody.Part.createFormData("file", "record.m4a", body)
        val res = api.transcribe(part)
        if (!res.isSuccessful) return ""
        val t = res.body()?.text?.trim().orEmpty()
        val err = res.body()?.error
        if (!err.isNullOrBlank()) return ""
        return t
    }

    private suspend fun callAi(text: String, destinationForRequest: String? = null): Pair<String, String> =
        withContext(Dispatchers.IO) {
            val dest = destinationForRequest ?: currentDestination
            val r = api.ai(
                AiRequest(
                    text = text,
                    currentDestination = dest,
                ),
            )
            if (!r.isSuccessful) return@withContext "" to "chat"
            val body = r.body()
            (body?.reply.orEmpty()) to (body?.intent ?: "chat")
        }

    /** 處理一段新錄音；回傳是否應結束整個流程 */
    suspend fun onRecordedAudio(audio: ByteArray): Boolean {
        val raw = transcribe(audio)
        val userInput = clean(raw)
        val bye = listOf("結束導航", "结束导航", "再見", "再见", "結束", "结束", "掰掰")
        if (bye.any { userInput.contains(it) }) {
            val msg = if (state == State.NAVIGATING) "已結束導航，下次再見。" else "好的，下次再見。"
            ports.speak(msg)
            return true
        }

        when (state) {
            State.WAIT_START -> {
                if (userInput.contains("開始") || userInput.contains("开始")) {
                    state = State.WAIT_DESTINATION
                    ports.speak("請說出你想去的地點。")
                } else {
                    ports.speak("若要開始導航，請說「開始」。若要離開，請說「結束」。")
                }
            }
            State.WAIT_DESTINATION -> {
                if (userInput.isEmpty()) {
                    ports.speak("我沒有聽清楚目的地，你可以再說一次嗎？")
                    return false
                }
                val destinationText = userInput
                ports.speak("導航中，請稍等。")
                val query = "帶我去$destinationText"
                val (replyText, _) = callAi(query, destinationForRequest = destinationText)
                if (replyText.isEmpty()) {
                    ports.speak("目前無法取得導航結果，請稍後再試。")
                    state = State.WAIT_START
                    return false
                }
                currentDestination = destinationText
                ports.speak("已找到最佳路徑。以下是路線說明。")
                ports.speak(replyText)
                state = State.NAVIGATING
                ports.speak("導航中。如需結束，請說「結束導航」。")
            }
            State.NAVIGATING -> {
                if (userInput.isEmpty()) {
                    ports.speak("我沒有聽清楚，你可以再說一次嗎？")
                    return false
                }
                val (replyText, intent) = callAi(userInput)
                if (replyText.isNotEmpty()) {
                    ports.speak(replyText)
                } else {
                    ports.speak("導航中。如需結束，請說「結束導航」。")
                }
                val reroute = listOf("改去", "改成", "換到", "不要去了", "改導航")
                if (intent == "navigate" && reroute.any { userInput.contains(it) }) {
                    currentDestination = userInput
                }
            }
        }
        return false
    }

    fun reset() {
        state = State.WAIT_START
        currentDestination = null
    }
}
