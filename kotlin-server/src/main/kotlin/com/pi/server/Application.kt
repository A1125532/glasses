package com.pi.server

import com.pi.server.models.AiRequest
import com.pi.server.models.AiResponse
import com.pi.server.models.NavigateTickRequest
import com.pi.server.models.NavigateTickResponse
import com.pi.server.models.SimpleError
import com.pi.server.models.StatusResponse
import com.pi.server.models.TranscribeResponse
import com.pi.server.services.AiPipeline
import com.pi.server.services.LocationService
import com.pi.server.services.NavigationService
import com.pi.server.services.OpenAiService
import com.pi.server.services.createServerHttpClient
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.PartData
import io.ktor.http.content.forEachPart
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.request.receiveMultipart
import io.ktor.server.response.respond
import io.ktor.server.response.respondFile
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.utils.io.jvm.javaio.copyTo
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File

fun main() {
    val port = System.getenv("PORT")?.toIntOrNull() ?: 8000
    embeddedServer(Netty, port = port, host = "0.0.0.0", module = Application::module)
        .start(wait = true)
}

fun Application.module() {
    val http = createServerHttpClient()
    val openAi = OpenAiService(http)
    val nav = NavigationService(http)
    val location = LocationService(http)
    val pipeline = AiPipeline(openAi, nav, location)

    install(ContentNegotiation) {
        json(
            Json {
                ignoreUnknownKeys = true
                prettyPrint = false
                encodeDefaults = true
            },
        )
    }
    install(CORS) {
        anyHost()
        allowHeader(HttpHeaders.ContentType)
        allowHeader(HttpHeaders.Authorization)
        allowMethod(io.ktor.http.HttpMethod.Get)
        allowMethod(io.ktor.http.HttpMethod.Post)
        allowMethod(io.ktor.http.HttpMethod.Options)
    }

    routing {
        get("/") {
            call.respond(StatusResponse("ok", "Pi AI Server (Kotlin/Ktor) is running."))
        }

        get("/app") {
            val f = File(Config.staticDir, "index.html")
            if (!f.isFile) {
                call.respond(HttpStatusCode.NotFound, SimpleError("static/index.html not found"))
            } else {
                call.respondFile(f)
            }
        }

        post("/navigate_tick") {
            val body = call.receive<NavigateTickRequest>()
            call.respond(pipeline.handleNavigateTick(body))
        }

        post("/ai") {
            val body = call.receive<AiRequest>()
            call.respond(pipeline.handleAi(body))
        }

        post("/transcribe") {
            var bytes: ByteArray? = null
            var filename = "audio.webm"
            call.receiveMultipart().forEachPart { part ->
                when (part) {
                    is PartData.FileItem -> {
                        filename = part.originalFileName ?: filename
                        if (!filename.contains('.')) filename += ".webm"
                        val out = ByteArrayOutputStream()
                        part.provider().copyTo(out)
                        bytes = out.toByteArray()
                    }
                    else -> Unit
                }
                part.dispose()
            }
            val b = bytes
            if (b == null || b.size < 200) {
                call.respond(TranscribeResponse(text = "", error = "錄音太短或空白"))
                return@post
            }
            val (text, err) = openAi.transcribeAudio(b, filename)
            call.respond(TranscribeResponse(text = text, error = err))
        }
    }
}
