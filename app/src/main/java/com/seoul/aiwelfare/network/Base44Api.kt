package com.seoul.aiwelfare.network

import com.seoul.aiwelfare.data.model.ConversationSession
import com.seoul.aiwelfare.data.model.ConversationTurn
import com.seoul.aiwelfare.data.model.Subject
import com.seoul.aiwelfare.network.dto.DagloSttRequest
import com.seoul.aiwelfare.network.dto.DagloSttResponse
import com.seoul.aiwelfare.network.dto.FillerTtsResponse
import com.seoul.aiwelfare.network.dto.LocationPingRequest
import com.seoul.aiwelfare.network.dto.LocationPingResponse
import com.seoul.aiwelfare.network.dto.ProcessAudioRequest
import com.seoul.aiwelfare.network.dto.ProcessAudioResponse
import com.seoul.aiwelfare.network.dto.TtsGenerateRequest
import com.seoul.aiwelfare.network.dto.TtsGenerateResponse
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path

/**
 * Retrofit interface mirroring the @base44/sdk JS client.
 * Function invoke:  POST /api/apps/{appId}/functions/{functionName}
 * Entity CRUD:      /api/apps/{appId}/entities/{entityName}[/{id}]
 *
 * The {appId} path is injected via OkHttp interceptor so callers don't need to repeat it.
 */
interface Base44Api {

    // ---------- Functions ----------

    @POST("api/apps/{appId}/functions/processAudio")
    suspend fun processAudio(
        @Path("appId") appId: String,
        @Body body: ProcessAudioRequest
    ): ProcessAudioResponse

    @POST("api/apps/{appId}/functions/dagloStreamingSTT")
    suspend fun dagloStreamingStt(
        @Path("appId") appId: String,
        @Body body: DagloSttRequest
    ): DagloSttResponse

    @POST("api/apps/{appId}/functions/dagloTTS")
    suspend fun dagloTts(
        @Path("appId") appId: String,
        @Body body: TtsGenerateRequest
    ): TtsGenerateResponse

    @POST("api/apps/{appId}/functions/ttsGenerate")
    suspend fun ttsGenerate(
        @Path("appId") appId: String,
        @Body body: TtsGenerateRequest
    ): Map<String, Any?>

    @POST("api/apps/{appId}/functions/generateFillerTTS")
    suspend fun generateFillerTts(
        @Path("appId") appId: String,
        @Body body: Map<String, String> = emptyMap()
    ): FillerTtsResponse

    @POST("api/apps/{appId}/functions/recordLocation")
    suspend fun recordLocation(
        @Path("appId") appId: String,
        @Body body: LocationPingRequest
    ): LocationPingResponse

    // ---------- Entities ----------

    @GET("api/apps/{appId}/entities/User/me")
    suspend fun me(@Path("appId") appId: String): Map<String, Any?>

    @GET("api/apps/{appId}/entities/Subject/{id}")
    suspend fun getSubject(
        @Path("appId") appId: String,
        @Path("id") id: String
    ): Subject

    @POST("api/apps/{appId}/entities/ConversationSession")
    suspend fun createSession(
        @Path("appId") appId: String,
        @Body body: ConversationSession
    ): ConversationSession

    @PUT("api/apps/{appId}/entities/ConversationSession/{id}")
    suspend fun updateSession(
        @Path("appId") appId: String,
        @Path("id") id: String,
        @Body body: ConversationSession
    ): ConversationSession

    @POST("api/apps/{appId}/entities/ConversationTurn")
    suspend fun createTurn(
        @Path("appId") appId: String,
        @Body body: ConversationTurn
    ): ConversationTurn
}
