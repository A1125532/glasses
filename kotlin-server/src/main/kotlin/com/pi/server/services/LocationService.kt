package com.pi.server.services

import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.engine.cio.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 對應 Python location_utils.get_current_location() 在雲端／Linux 常落到 IP 定位。
 * 使用 ip-api.com（與伺服器出口 IP 對應；若客戶端有傳 origin 則應優先使用客戶端座標）。
 */
class LocationService(private val http: HttpClient) {

    suspend fun getCurrentLocation(): Pair<Double?, Double?> {
        return try {
            val body = http.get("http://ip-api.com/json/").bodyAsText()
            val el = Json.parseToJsonElement(body).jsonObject
            if (el["status"]?.jsonPrimitive?.content != "success") return null to null
            val lat = el["lat"]?.jsonPrimitive?.content?.toDoubleOrNull()
            val lon = el["lon"]?.jsonPrimitive?.content?.toDoubleOrNull()
            lat to lon
        } catch (_: Exception) {
            null to null
        }
    }
}

fun createServerHttpClient(): HttpClient = HttpClient(CIO) {
    engine { requestTimeout = 60_000 }
}
