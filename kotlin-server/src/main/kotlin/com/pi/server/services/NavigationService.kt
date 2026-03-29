package com.pi.server.services

import com.pi.server.Config
import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class RouteLeg(
    val distanceValueMeters: Double,
    val distanceText: String,
    val startAddress: String,
    val endAddress: String,
    val durationText: String,
)

data class RouteStep(
    val text: String,
    val distance: String,
    val endLat: Double,
    val endLng: Double,
)

class NavigationService(private val http: HttpClient) {

    private val key: String?
        get() = Config.googleMapsApiKey

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun getDirections(origin: String, destination: String, mode: String = "driving"): String {
        val k = key ?: return "尚未設定 GOOGLE_MAPS_API_KEY，無法查詢路線。"
        val url = "https://maps.googleapis.com/maps/api/directions/json"
        val res = http.get(url) {
            parameter("origin", origin)
            parameter("destination", destination)
            parameter("mode", mode)
            parameter("language", "zh-TW")
            parameter("key", k)
        }.bodyAsText()
        val root = json.parseToJsonElement(res).jsonObject
        if (root["status"]?.jsonPrimitive?.content != "OK") {
            return "抱歉，找不到可行的路線。"
        }
        val leg = root["routes"]!!.jsonArray[0].jsonObject["legs"]!!.jsonArray[0].jsonObject
        val dist = leg["distance"]!!.jsonObject["text"]!!.jsonPrimitive.content
        val dur = leg["duration"]!!.jsonObject["text"]!!.jsonPrimitive.content
        val start = leg["start_address"]!!.jsonPrimitive.content
        val end = leg["end_address"]!!.jsonPrimitive.content
        return "從 $start 到 $end 約需 $dur，距離 $dist。"
    }

    suspend fun findNearbyPlaces(keyword: String, lat: Double, lng: Double, radius: Int = 3000): Pair<String?, String> {
        val k = key ?: return null to "尚未設定 GOOGLE_MAPS_API_KEY，無法搜尋附近地點。"
        val keywordMap = mapOf(
            "餐廳" to "restaurant",
            "飯店" to "hotel",
            "旅館" to "hotel",
            "超商" to "convenience store",
            "便利商店" to "convenience store",
            "7-11" to "convenience store",
            "711" to "convenience store",
            "咖啡" to "cafe",
            "咖啡廳" to "cafe",
            "加油站" to "gas station",
            "醫院" to "hospital",
            "藥局" to "pharmacy",
            "學校" to "school",
            "公園" to "park",
            "銀行" to "bank",
            "停車場" to "parking",
            "超市" to "supermarket",
            "百貨" to "shopping mall",
        )
        val searchTerm = keywordMap[keyword] ?: keyword
        val url = "https://maps.googleapis.com/maps/api/place/nearbysearch/json"
        val res = http.get(url) {
            parameter("key", k)
            parameter("location", "$lat,$lng")
            parameter("radius", radius)
            parameter("keyword", searchTerm)
            parameter("language", "zh-TW")
        }.bodyAsText()
        val data = json.parseToJsonElement(res).jsonObject
        val results = data["results"]?.jsonArray
            ?: return null to "附近沒有找到關於「$keyword」的地點，可以試試說『餐廳』或『超商』等較大的類別。"
        if (results.isEmpty()) {
            return null to
                "附近沒有找到關於「$keyword」的地點，可以試試說『餐廳』或『超商』等較大的類別。"
        }
        val nearest = results[0].jsonObject
        val name = nearest["name"]!!.jsonPrimitive.content
        val address = nearest["vicinity"]?.jsonPrimitive?.content ?: "無地址資訊"
        return name to "離你最近的是「$name」，地址在 $address。"
    }

    private suspend fun geocodeAddress(address: String): Triple<Double?, Double?, String> {
        val k = key ?: return Triple(null, null, address)
        val coordRegex = Regex("^-?\\d+\\.?\\d*,-?\\d+\\.?\\d*$")
        if (coordRegex.matches(address)) {
            val parts = address.split(",")
            val la = parts[0].toDoubleOrNull()
            val ln = parts[1].toDoubleOrNull()
            return Triple(la, ln, address)
        }
        val url = "https://maps.googleapis.com/maps/api/geocode/json"
        val res = http.get(url) {
            parameter("address", address)
            parameter("language", "zh-TW")
            parameter("key", k)
        }.bodyAsText()
        val root = json.parseToJsonElement(res).jsonObject
        if (root["status"]?.jsonPrimitive?.content != "OK") return Triple(null, null, address)
        val results = root["results"]?.jsonArray ?: return Triple(null, null, address)
        if (results.isEmpty()) return Triple(null, null, address)
        val first = results[0].jsonObject
        val loc = first["geometry"]!!.jsonObject["location"]!!.jsonObject
        val lat = loc["lat"]!!.jsonPrimitive.content.toDoubleOrNull() ?: return Triple(null, null, address)
        val lng = loc["lng"]!!.jsonPrimitive.content.toDoubleOrNull() ?: return Triple(null, null, address)
        val formatted = first["formatted_address"]!!.jsonPrimitive.content
        return Triple(lat, lng, formatted)
    }

    suspend fun getDirectionsStepwise(
        origin: String,
        destination: String,
        mode: String = "walking",
    ): Pair<RouteLeg?, List<RouteStep>> {
        val k = key ?: return null to listOf(RouteStep("尚未設定 GOOGLE_MAPS_API_KEY，無法導航。", "", 0.0, 0.0))

        var dest = destination
        val (dlat, dlng, dformatted) = geocodeAddress(destination)
        dest = when {
            dlat != null && dlng != null -> "$dlat,$dlng"
            dformatted.isNotEmpty() && dlat == null -> dformatted
            else -> destination
        }

        val url = "https://maps.googleapis.com/maps/api/directions/json"
        val res = http.get(url) {
            parameter("origin", origin)
            parameter("destination", dest)
            parameter("mode", mode)
            parameter("language", "zh-TW")
            parameter("key", k)
        }.bodyAsText()
        val root = json.parseToJsonElement(res).jsonObject
        val status = root["status"]?.jsonPrimitive?.content
        if (status != "OK") {
            val msg = when (status) {
                "ZERO_RESULTS" -> "抱歉，找不到從起點到「$dest」的路線。"
                "NOT_FOUND" -> "抱歉，找不到目的地「$dest」。"
                "REQUEST_DENIED" -> "API 請求被拒絕，請檢查 API key 是否正確。"
                else -> "抱歉，找不到可行的路線。"
            }
            return null to listOf(RouteStep(msg, "", 0.0, 0.0))
        }

        val legJo = root["routes"]!!.jsonArray[0].jsonObject["legs"]!!.jsonArray[0].jsonObject
        val distObj = legJo["distance"]!!.jsonObject
        val distVal = distObj["value"]!!.jsonPrimitive.content.toDoubleOrNull() ?: 0.0
        val distText = distObj["text"]!!.jsonPrimitive.content
        val startAddr = legJo["start_address"]!!.jsonPrimitive.content
        val endAddr = legJo["end_address"]!!.jsonPrimitive.content
        val durText = legJo["duration"]!!.jsonObject["text"]!!.jsonPrimitive.content

        val leg = RouteLeg(distVal, distText, startAddr, endAddr, durText)
        val stepsRaw = legJo["steps"]!!.jsonArray
        val steps = stepsRaw.map { s ->
            val jo = s.jsonObject
            val html = jo["html_instructions"]!!.jsonPrimitive.content
            val plain = html.replace(Regex("<[^>]+>"), "")
            val distT = jo["distance"]!!.jsonObject["text"]!!.jsonPrimitive.content
            val endLoc = jo["end_location"]!!.jsonObject
            val elat = endLoc["lat"]!!.jsonPrimitive.doubleOrNull ?: 0.0
            val elng = endLoc["lng"]!!.jsonPrimitive.doubleOrNull ?: 0.0
            RouteStep(plain, distT, elat, elng)
        }
        return leg to steps
    }
}
