package com.keiranhaas.fantasymatchupnotifications

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

object LogoLoader {

    private const val MAX_BYTES = 2_000_000L
    private const val TARGET_PIXELS = 256

    private val allowedSuffixes = listOf("espncdn.com", "espn.com", "espn.net")

    private val cache = LruCache<String, Bitmap>(6)

    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    fun load(url: String): Bitmap? {
        if (url.isBlank()) return null
        cache.get(url)?.let { return it }

        var current = url

        for (hop in 0..3) {
            val httpUrl = current.toHttpUrlOrNull() ?: return null
            if (!httpUrl.isHttps || !isAllowedHost(httpUrl.host)) return null

            try {
                client.newCall(Request.Builder().url(httpUrl).get().build()).execute().use { response ->
                    if (response.isRedirect) {
                        current = response.header("Location")
                            ?.let { httpUrl.resolve(it) }
                            ?.toString()
                            ?: return null
                    } else {
                        if (!response.isSuccessful) return null
                        val body = response.body ?: return null
                        if (body.contentLength() > MAX_BYTES) return null

                        val source = body.source()
                        source.request(MAX_BYTES + 1)
                        if (source.buffer.size > MAX_BYTES) return null

                        val bitmap = decode(source.buffer.readByteArray()) ?: return null
                        cache.put(url, bitmap)
                        return bitmap
                    }
                }
            } catch (_: IOException) {
                return null
            }
        }

        return null
    }

    private fun isAllowedHost(host: String): Boolean {
        val lower = host.lowercase()
        return allowedSuffixes.any { lower == it || lower.endsWith(".$it") }
    }

    private fun decode(bytes: ByteArray): Bitmap? {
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
}