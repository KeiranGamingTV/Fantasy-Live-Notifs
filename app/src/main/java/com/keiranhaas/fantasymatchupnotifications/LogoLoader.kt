package com.keiranhaas.fantasymatchupnotifications

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.util.LruCache
import com.caverock.androidsvg.SVG
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

object LogoLoader {

    private const val MAX_BYTES = 2_000_000L
    private const val TARGET_PIXELS = 256
    private const val COOKIE_HOST = "mystique-api.fantasy.espn.com"

    private val allowedSuffixes = listOf("espncdn.com", "espn.com", "espn.net")

    private val cache = LruCache<String, Bitmap>(6)

    private val results = LinkedHashMap<String, String>()
    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status.asStateFlow()

    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    @Synchronized
    private fun report(slot: String, text: String) {
        results[slot] = text
        _status.value = results.entries.joinToString(" · ") { "${it.key}: ${it.value}" }
    }

    fun load(url: String, slot: String, session: EspnSession?): Bitmap? {
        if (url.isBlank()) {
            report(slot, "ESPN sent no logo")
            return null
        }
        cache.get(url)?.let {
            report(slot, "ok")
            return it
        }

        var current = url

        for (hop in 0..3) {
            val parsed = current.toHttpUrlOrNull()
            if (parsed == null) {
                report(slot, "bad URL")
                return null
            }

            val httpUrl = if (parsed.isHttps) {
                parsed
            } else {
                parsed.newBuilder().scheme("https").build()
            }

            if (!isAllowedHost(httpUrl.host)) {
                report(slot, "blocked host ${httpUrl.host}")
                return null
            }

            try {
                val builder = Request.Builder()
                    .url(httpUrl)
                    .header("Accept", "*/*")
                    .get()

                if (session != null && httpUrl.host == COOKIE_HOST) {
                    builder.header("Cookie", "espn_s2=${session.espnS2}; SWID=${session.swid}")
                }

                val request = builder.build()

                client.newCall(request).execute().use { response ->
                    if (response.isRedirect) {
                        val next = response.header("Location")?.let { httpUrl.resolve(it) }
                        if (next == null) {
                            report(slot, "bad redirect")
                            return null
                        }
                        current = next.toString()
                    } else {
                        if (!response.isSuccessful) {
                            report(
                                slot,
                                "HTTP ${response.code} ${httpUrl.host}${httpUrl.encodedPath.take(80)}"
                            )
                            return null
                        }
                        val body = response.body
                        if (body == null) {
                            report(slot, "empty response")
                            return null
                        }
                        if (body.contentLength() > MAX_BYTES) {
                            report(slot, "too large")
                            return null
                        }

                        val source = body.source()
                        source.request(MAX_BYTES + 1)
                        if (source.buffer.size > MAX_BYTES) {
                            report(slot, "too large")
                            return null
                        }

                        val bitmap = decode(source.buffer.readByteArray())
                        if (bitmap == null) {
                            report(slot, "unreadable image")
                            return null
                        }

                        cache.put(url, bitmap)
                        report(slot, "ok")
                        return bitmap
                    }
                }
            } catch (_: IOException) {
                report(slot, "network error")
                return null
            }
        }

        report(slot, "too many redirects")
        return null
    }

    private fun isAllowedHost(host: String): Boolean {
        val lower = host.lowercase()
        return allowedSuffixes.any { lower == it || lower.endsWith(".$it") }
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        return decodeRaster(bytes) ?: decodeSvg(bytes)
    }

    private fun decodeRaster(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= TARGET_PIXELS) {
            sample *= 2
        }

        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private fun decodeSvg(bytes: ByteArray): Bitmap? {
        return try {
            val svg = SVG.getFromInputStream(ByteArrayInputStream(bytes))
            val width = svg.documentWidth
            val height = svg.documentHeight
            if (svg.documentViewBox == null && width > 0f && height > 0f) {
                svg.setDocumentViewBox(0f, 0f, width, height)
            }
            svg.setDocumentWidth(TARGET_PIXELS.toFloat())
            svg.setDocumentHeight(TARGET_PIXELS.toFloat())

            val bitmap = Bitmap.createBitmap(
                TARGET_PIXELS,
                TARGET_PIXELS,
                Bitmap.Config.ARGB_8888
            )
            svg.renderToCanvas(Canvas(bitmap))
            bitmap
        } catch (_: Exception) {
            null
        }
    }
}