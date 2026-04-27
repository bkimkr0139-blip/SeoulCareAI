package com.seoul.aiwelfare.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.time.ZoneId
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Provides real-world context to inject into LLM prompts so the AI doesn't fabricate facts:
 *  - Current Korean local time / date / day-of-week (always available, free)
 *  - Current Seoul weather from wttr.in (cached 15 min, no API key needed)
 *
 * Used by [com.seoul.aiwelfare.service.CallService] when the elder asks about weather/time —
 * the prefix is prepended to the transcript before sending to processAudio so the LLM has
 * accurate ground truth to base its answer on.
 */
@Singleton
class WeatherContextService @Inject constructor(
    private val okHttp: OkHttpClient
) {
    private var cachedWeather: String? = null
    private var cachedAt: Long = 0L
    private val ttlMs = 15 * 60 * 1000L  // 15 minutes

    companion object {
        private val WEATHER_KEYWORDS = listOf(
            "날씨", "비", "눈", "춥", "더워", "추워", "더운",
            "온도", "기온", "쌀쌀", "포근", "맑", "흐", "바람", "산책"
        )

        /**
         * Centralized weather-keyword detection so [com.seoul.aiwelfare.service.CallService] and
         * any other caller agree on what constitutes a "weather question". When this returns
         * true, the verbal "잠깐 검색해 볼게요" filler should fire and a fresh weather fetch should
         * be pre-warmed so the AI's response is grounded in real data instead of fabrication.
         */
        fun mentionsWeather(text: String): Boolean = WEATHER_KEYWORDS.any { text.contains(it) }
    }

    /** Concise local time/date string for prompt injection. Always returns. */
    fun localTimeContext(): String {
        val now = ZonedDateTime.now(ZoneId.of("Asia/Seoul"))
        val days = listOf("월", "화", "수", "목", "금", "토", "일")
        val day = days[now.dayOfWeek.value - 1]
        return "현재 시각: ${now.year}년 ${now.monthValue}월 ${now.dayOfMonth}일 ${day}요일 " +
            String.format("%d시 %02d분", now.hour, now.minute)
    }

    /** Returns short weather string ("맑음 +15°C") or null if fetch fails. Cached 15 min. */
    suspend fun currentWeather(city: String = "Seoul"): String? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (cachedWeather != null && now - cachedAt < ttlMs) return@withContext cachedWeather

        runCatching {
            val req = Request.Builder()
                .url("https://wttr.in/$city?format=%C+%t&lang=ko")
                .header("User-Agent", "curl/8")  // wttr.in returns plain text for curl-style UA
                .build()
            okHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val text = resp.body?.string()?.trim()
                if (!text.isNullOrBlank() && !text.startsWith("Unknown") && text.length < 60) {
                    cachedWeather = text
                    cachedAt = now
                    Timber.i("Weather fetched: %s", text)
                    text
                } else null
            }
        }.getOrElse {
            Timber.w(it, "Weather fetch failed")
            null
        }
    }
}
