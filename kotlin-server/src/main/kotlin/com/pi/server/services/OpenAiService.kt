package com.pi.server.services

import com.pi.server.Config
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.request.*
import io.ktor.client.request.forms.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class OpenAiService(private val http: HttpClient) {

    private val key: String?
        get() = Config.openAiApiKey

    private val json = Json { ignoreUnknownKeys = true }

    companion object {
        const val INTENT_SYSTEM_PROMPT = """你是一個智慧語音助理，請根據使用者語句判斷意圖。
請只輸出 JSON 格式，包含以下三種 intent：
1️⃣ "navigate"：使用者想去某個地點，請回傳 "destination"
2️⃣ "search"：使用者想找附近的東西，請回傳 "keyword"
3️⃣ "chat"：一般對話
---
範例：
{"intent": "navigate", "destination": "台北101"}
{"intent": "search", "keyword": "餐廳"}
{"intent": "chat"}"""

        const val CHAT_SYSTEM_PROMPT = "你是一個語音導航助理，請用簡短清楚的中文回答。"
    }

    suspend fun analyzeIntent(userInput: String): Map<String, String> {
        val k = key ?: return mapOf("intent" to "chat")
        val body = buildJsonObject {
            put("model", JsonPrimitive("gpt-4o-mini"))
            put("temperature", JsonPrimitive(0))
            putJsonArray("messages") {
                add(buildJsonObject {
                    put("role", JsonPrimitive("system"))
                    put("content", JsonPrimitive(INTENT_SYSTEM_PROMPT))
                })
                add(buildJsonObject {
                    put("role", JsonPrimitive("user"))
                    put("content", JsonPrimitive(userInput))
                })
            }
        }
        val res = http.post("https://api.openai.com/v1/chat/completions") {
            header(HttpHeaders.Authorization, "Bearer $k")
            header(HttpHeaders.ContentType, ContentType.Application.Json)
            setBody(body.toString())
        }
        val text = res.bodyAsText()
        val root = json.parseToJsonElement(text).jsonObject
        val content = root["choices"]?.jsonArray?.get(0)?.jsonObject
            ?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content
            ?: return mapOf("intent" to "chat")
        val cleaned = stripJsonFence(content)
        return try {
            val o = json.parseToJsonElement(cleaned).jsonObject
            mapOf(
                "intent" to (o["intent"]?.jsonPrimitive?.content ?: "chat"),
                "destination" to (o["destination"]?.jsonPrimitive?.content ?: ""),
                "keyword" to (o["keyword"]?.jsonPrimitive?.content ?: ""),
            )
        } catch (_: Exception) {
            mapOf("intent" to "chat")
        }
    }

    suspend fun chatFullReply(conversationHistory: MutableList<JsonObject>, userInput: String): String {
        val k = key ?: return "目前無法連線到聊天服務。"
        conversationHistory.add(
            buildJsonObject {
                put("role", JsonPrimitive("user"))
                put("content", JsonPrimitive(userInput))
            },
        )
        val body = buildJsonObject {
            put("model", JsonPrimitive("gpt-4o-mini"))
            put("temperature", JsonPrimitive(0.6))
            put("messages", JsonArray(conversationHistory))
        }
        val res = http.post("https://api.openai.com/v1/chat/completions") {
            header(HttpHeaders.Authorization, "Bearer $k")
            header(HttpHeaders.ContentType, ContentType.Application.Json)
            setBody(body.toString())
        }
        val text = res.bodyAsText()
        val root = json.parseToJsonElement(text).jsonObject
        val reply = root["choices"]?.jsonArray?.get(0)?.jsonObject
            ?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content
            ?: return "目前無法取得回覆。"
        conversationHistory.add(
            buildJsonObject {
                put("role", JsonPrimitive("assistant"))
                put("content", JsonPrimitive(reply))
            },
        )
        return reply.trim()
    }

    suspend fun transcribeAudio(bytes: ByteArray, filename: String): Pair<String, String?> {
        val k = key ?: return "" to "未設定 OPENAI_API_KEY，無法語音轉文字。"
        return try {
            val res = http.submitFormWithBinaryData(
                url = "https://api.openai.com/v1/audio/transcriptions",
                formData = formData {
                    append("model", "whisper-1")
                    append("language", "zh")
                    append("file", bytes, Headers.build {
                        append(HttpHeaders.ContentDisposition, "filename=\"$filename\"")
                    })
                },
            ) {
                header(HttpHeaders.Authorization, "Bearer $k")
            }
            val text = res.bodyAsText()
            val root = json.parseToJsonElement(text).jsonObject
            val t = root["text"]?.jsonPrimitive?.content?.trim() ?: ""
            t to null
        } catch (e: Exception) {
            "" to (e.message ?: "轉寫失敗")
        }
    }

    private fun stripJsonFence(s: String): String {
        var t = s.trim()
        if (t.startsWith("```")) {
            t = t.removePrefix("```json").removePrefix("```").trim()
            if (t.endsWith("```")) t = t.removeSuffix("```").trim()
        }
        return t
    }
}
