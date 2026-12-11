package com.keiranhaas.fantasymatchupnotifications.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors =
    lightColorScheme(
        primary = Color(0xFF315FA8),
        secondary = Color(0xFF516074),
        tertiary = Color(0xFF67587A)
    )

private val DarkColors =
    darkColorScheme(
        primary = Color(0xFFABC7FF),
        secondary = Color(0xFFBBC7DB),
        tertiary = Color(0xFFD2BDE8)
    )

@Composable
fun FantasyLiveNotifsTheme(
    darkTheme: Boolean =
        isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {

    MaterialTheme(
        colorScheme =
            if (darkTheme) {
                DarkColors
            } else {
                LightColors
            },
        content = content
    )
}