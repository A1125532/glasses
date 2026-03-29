package com.pi.server.services

import com.pi.server.models.AiRequest
import com.pi.server.models.AiResponse
import com.pi.server.models.ChatMessage
import com.pi.server.models.NavigateTickRequest
import com.pi.server.models.NavigateTickResponse
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

class AiPipeline(
    private val openAi: OpenAiService,
    private val nav: NavigationService,
    private val location: LocationService,
) {

    fun cleanInput(userInput: String): String =
        userInput.replace("！", "").replace("!", "").replace("。", "").replace(".", "").trim()

    private suspend fun getOriginLatLng(originParam: String?): Pair<Double?, Double?> {
        if (!originParam.isNullOrBlank() && "," in originParam) {
            val parts = originParam.trim().split(",")
            if (parts.size == 2) {
                val lat = parts[0].toDoubleOrNull()
                val lng = parts[1].toDoubleOrNull()
                if (lat != null && lng != null && lat in -90.0..90.0 && lng in -180.0..180.0) {
                    return lat to lng
                }
            }
        }
        return location.getCurrentLocation()
    }

    suspend fun handleNavigateTick(body: NavigateTickRequest): NavigateTickResponse {
        val parts = body.origin.trim().split(",")
        if (parts.size != 2) {
            return NavigateTickResponse("", "", 0.0, 0, false, error = "座標格式錯誤")
        }
        val lat = parts[0].toDoubleOrNull()
        val lng = parts[1].toDoubleOrNull()
        if (lat == null || lng == null) {
            return NavigateTickResponse("", "", 0.0, 0, false, error = "座標無法解析")
        }
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0) {
            return NavigateTickResponse("", "", 0.0, 0, false, error = "座標超出範圍")
        }
        val origin = "$lat,$lng"
        val (leg, steps) = nav.getDirectionsStepwise(origin, body.currentDestination)
        if (leg == null || steps.isEmpty()) {
            val err = steps.firstOrNull()?.text?.takeIf { it.isNotBlank() } ?: "無法取得路線"
            return NavigateTickResponse("", "", 0.0, 0, false, error = err)
        }
        val remainingM = leg.distanceValueMeters
        val first = steps[0]
        val firstKey = first.text.take(80)
        var warn = false
        var offMsg = ""
        val lastRm = body.lastRemainingM
        if (lastRm != null && remainingM > lastRm + 120) {
            warn = true
            offMsg = "您可能偏離路線，已重新計算。接下來${first.text}，約 ${first.distance}。"
        }
        val instruction = when {
            remainingM < 80 && steps.size <= 1 -> "即將抵達目的地。${first.text}，約 ${first.distance}。"
            warn -> offMsg
            else -> "接下來${first.text}，約 ${first.distance}。"
        }
        return NavigateTickResponse(
            instruction = instruction,
            firstStepKey = firstKey,
            remainingM = remainingM,
            stepsCount = steps.size,
            warnOffRoute = warn,
            offRouteMessage = offMsg,
            error = null,
        )
    }

    suspend fun handleAi(body: AiRequest): AiResponse {
        val userInput = body.text.trim()
        if (userInput.isEmpty()) {
            return AiResponse("我沒有聽清楚，你可以再說一次嗎？", "chat")
        }
        val clean = cleanInput(userInput)

        suspend fun originStr(): String? {
            val (la, ln) = getOriginLatLng(body.origin)
            return if (la != null && ln != null) "$la,$ln" else null
        }

        val dest = body.currentDestination?.trim()?.takeIf { it.isNotEmpty() }
        if (dest != null) {
            val nextStepKw = listOf("下一步", "繼續", "下一段", "接下來", "然後呢")
            if (nextStepKw.any { clean.contains(it) }) {
                val o = originStr()
                if (o == null) {
                    return AiResponse(
                        "我目前無法定位你的位置。請在瀏覽器允許定位權限，我才能依你現在的位置更新路線。",
                        "navigate",
                    )
                }
                val (leg, steps) = nav.getDirectionsStepwise(o, dest)
                if (leg == null || steps.isEmpty()) {
                    return AiResponse("無法取得路線。", "navigate", originUsed = o)
                }
                val take = minOf(2, steps.size)
                val chunk = steps.take(take)
                val parts = mutableListOf<String>()
                parts.add(
                    "已依你目前的所在位置更新路線。從 ${leg.startAddress} 出發，全程約 ${leg.distanceText}。",
                )
                chunk.forEachIndexed { i, s ->
                    parts.add("第 ${i + 1} 步：${s.text}，約 ${s.distance}。")
                }
                if (steps.size > take) {
                    parts.add("走完這段後說「下一步」，我會再依你當時的位置更新路線。")
                } else {
                    parts.add("照著走就會抵達目的地。")
                }
                return AiResponse(parts.joinToString(""), "navigate", originUsed = o)
            }

            val remainingKeywords = listOf(
                "還有多久", "多久到", "多遠", "距離", "還有多遠",
                "要走多久", "要多久", "需要多久", "走多久", "多久時間",
                "時間", "幾分鐘", "多長時間", "大概多久",
            )
            if (remainingKeywords.any { clean.contains(it) }) {
                val o = originStr()
                if (o == null) {
                    return AiResponse(
                        "我目前無法定位你的位置，暫時無法計算剩餘距離與時間。",
                        "navigate",
                    )
                }
                val navReply = nav.getDirections(o, dest, mode = "walking")
                return AiResponse(navReply, "navigate", originUsed = o)
            }
        }

        val bye = listOf("結束導航", "结束导航", "再見", "再见", "結束", "结束", "掰掰")
        if (bye.any { clean.contains(it) }) {
            return AiResponse("好的，已結束導航，下次再見！", "chat")
        }

        val intentData = openAi.analyzeIntent(clean)
        var intent = intentData["intent"] ?: "chat"

        if (intent == "navigate") {
            var destination = intentData["destination"]?.trim().orEmpty()
            if (destination.isEmpty() && dest != null) {
                destination = dest
            }
            if (destination.isEmpty()) {
                return AiResponse("請告訴我目的地，例如『帶我去高雄火車站』。", "navigate")
            }
            val o = originStr()
            if (o == null) {
                return AiResponse(
                    "我目前無法定位你的位置，請確認網路或 GPS 是否正常。",
                    "navigate",
                )
            }
            val (leg, steps) = nav.getDirectionsStepwise(o, destination)
            if (leg == null || steps.isEmpty()) {
                val err = steps.firstOrNull()?.text ?: "抱歉，找不到可行的路線。"
                return AiResponse(err, "navigate", originUsed = o)
            }
            val parts = mutableListOf<String>()
            parts.add(
                "好的，開始導航到「$destination」。從 ${leg.startAddress} 出發，全程約 ${leg.distanceText}。",
            )
            val firstN = 2
            steps.take(firstN).forEachIndexed { i, s ->
                parts.add("第 ${i + 1} 步：${s.text}，約 ${s.distance}。")
            }
            parts.add(
                "走完這段後說「下一步」，我會依你當時的位置更新路線。如需結束請說「結束導航」。",
            )
            return AiResponse(parts.joinToString(""), "navigate", originUsed = o)
        }

        if (intent == "search") {
            val keyword = intentData["keyword"]?.trim().orEmpty()
            if (keyword.isEmpty()) {
                return AiResponse("請告訴我你想找什麼，例如『附近有咖啡廳嗎？』。", "search")
            }
            val o = getOriginLatLng(body.origin)
            if (o.first == null || o.second == null) {
                return AiResponse(
                    "我目前無法定位你的位置，請確認網路或 GPS 是否正常。",
                    "search",
                )
            }
            val (_, info) = nav.findNearbyPlaces(keyword, o.first!!, o.second!!)
            return AiResponse(info, "search")
        }

        var systemContent = OpenAiService.CHAT_SYSTEM_PROMPT
        if (dest != null) {
            systemContent += "\n\n（目前使用者正在導航中，目的地是：「$dest」。回答時請記住這次導航的情境，簡短回應。）"
        }
        val conversationHistory = mutableListOf(
            buildJsonObject {
                put("role", JsonPrimitive("system"))
                put("content", JsonPrimitive(systemContent))
            },
        )
        body.conversationHistory?.forEach { m: ChatMessage ->
            conversationHistory.add(
                buildJsonObject {
                    put("role", JsonPrimitive(m.role))
                    put("content", JsonPrimitive(m.content))
                },
            )
        }
        val reply = openAi.chatFullReply(conversationHistory, userInput)
        return AiResponse(reply, "chat")
    }
}
