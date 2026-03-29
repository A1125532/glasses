package com.pi.rokid.nav.api

import okhttp3.MultipartBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.Part

interface PiNavApi {
    @POST("ai")
    suspend fun ai(@Body body: AiRequest): Response<AiResponse>

    @Multipart
    @POST("transcribe")
    suspend fun transcribe(@Part file: MultipartBody.Part): Response<TranscribeResponse>
}
