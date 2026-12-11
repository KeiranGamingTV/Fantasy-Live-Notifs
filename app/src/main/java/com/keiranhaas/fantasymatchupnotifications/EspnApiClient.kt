package com.keiranhaas.fantasymatchupnotifications

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

class EspnApiClient(
    private val sessionStore: SecureSessionStore
) {

    companion object {
        private const val BASE_URL =
            "https://lm-api-reads.fantasy.espn.com/apis/v3/games/ffl"

        private const val USER_AGENT =
            "FantasyLiveNotifs/1.0 Android"
    }

    private val client = OkHttpClient.Builder()
        .retryOnConnectionFailure(true)
        .build()

    fun getLeague(
        season: Int,
        leagueId: Long
    ): JSONObject {

        val session = sessionStore.getSession()

        val url =
            "$BASE_URL/seasons/$season/segments/0/leagues/$leagueId" +
                    "?view=mTeam" +
                    "&view=mSettings" +
                    "&view=mScoreboard" +
                    "&view=mLiveScoring"

        val requestBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")

        if (session != null) {
            requestBuilder.header(
                "Cookie",
                "espn_s2=${session.espnS2}; SWID=${session.swid}"
            )
        }

        client.newCall(
            requestBuilder.build()
        ).execute().use { response ->

            val body = response.body?.string().orEmpty()

            if (!response.isSuccessful) {
                throw EspnApiException(
                    response.code,
                    body
                )
            }

            if (body.isBlank()) {
                throw EspnApiException(
                    response.code,
                    "ESPN returned an empty response."
                )
            }

            return JSONObject(body)
        }
    }
}

class EspnApiException(
    val statusCode: Int,
    message: String
) : Exception(message)