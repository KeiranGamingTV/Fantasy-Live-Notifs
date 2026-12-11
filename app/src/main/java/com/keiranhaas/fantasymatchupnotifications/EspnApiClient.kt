package com.keiranhaas.fantasymatchupnotifications

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class EspnApiClient(
    private val sessionStore: SecureSessionStore
) {

    companion object {
        private const val LEAGUE_BASE_URL =
            "https://lm-api-reads.fantasy.espn.com/apis/v3/games/ffl"

        private const val FAN_API_BASE_URL =
            "https://fan.api.espn.com/apis/v2/fans"

        private const val USER_AGENT = "FantasyLiveNotifs/1.0 Android"

        private val client: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun getLeague(
        season: Int,
        leagueId: Long
    ): JSONObject {
        val url = LEAGUE_BASE_URL.toHttpUrl().newBuilder()
            .addPathSegments("seasons/$season/segments/0/leagues/$leagueId")
            .addQueryParameter("view", "mTeam")
            .addQueryParameter("view", "mSettings")
            .addQueryParameter("view", "mScoreboard")
            .addQueryParameter("view", "mLiveScoring")
            .build()

        return execute(url)
    }

    fun getFanProfile(): JSONObject {
        val session = sessionStore.getSession()
            ?: throw EspnApiException(401, "Not signed in to ESPN.")

        val url = FAN_API_BASE_URL.toHttpUrl().newBuilder()
            .addPathSegment(session.swid)
            .addQueryParameter("displayHiddenPrefs", "true")
            .addQueryParameter("context", "fantasy")
            .addQueryParameter("source", "espncom-fantasy-lm")
            .addQueryParameter("lang", "en")
            .addQueryParameter("region", "us")
            .build()

        return execute(url)
    }

    private fun execute(url: HttpUrl): JSONObject {
        val session = sessionStore.getSession()
            ?: throw EspnApiException(401, "Not signed in to ESPN.")

        val request = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .header("Cookie", "espn_s2=${session.espnS2}; SWID=${session.swid}")
            .build()

        val body = try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw EspnApiException(
                        response.code,
                        "ESPN returned HTTP ${response.code}."
                    )
                }
                response.body?.string().orEmpty()
            }
        } catch (exception: IOException) {
            throw EspnNetworkException(exception)
        }

        if (body.isBlank()) {
            throw EspnApiException(-1, "ESPN returned an empty response.")
        }

        return try {
            JSONObject(body)
        } catch (_: JSONException) {
            throw EspnApiException(-1, "ESPN returned data the app couldn't read.")
        }
    }
}

class EspnApiException(
    val statusCode: Int,
    message: String
) : Exception(message) {
    val isAuthFailure: Boolean
        get() = statusCode == 401 || statusCode == 403
}

class EspnNetworkException(
    cause: IOException
) : Exception("Couldn't reach ESPN.", cause)