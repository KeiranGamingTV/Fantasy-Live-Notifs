package com.keiranhaas.fantasymatchupnotifications

import android.content.Context

class AppPrefs(
    context: Context
) {

    private val preferences =
        context.getSharedPreferences(
            "fantasy_preferences",
            Context.MODE_PRIVATE
        )

    var leagueId: Long?
        get() = if (preferences.contains("league_id")) {
            preferences.getLong("league_id", 0L)
        } else {
            null
        }
        set(value) {
            preferences.edit()
                .apply {
                    if (value == null) {
                        remove("league_id")
                    } else {
                        putLong("league_id", value)
                    }
                }
                .apply()
        }

    var season: Int?
        get() = if (preferences.contains("season")) {
            preferences.getInt("season", 0)
        } else {
            null
        }
        set(value) {
            preferences.edit()
                .apply {
                    if (value == null) {
                        remove("season")
                    } else {
                        putInt("season", value)
                    }
                }
                .apply()
        }

    var teamId: Int?
        get() = if (preferences.contains("team_id")) {
            preferences.getInt("team_id", 0)
        } else {
            null
        }
        set(value) {
            preferences.edit()
                .apply {
                    if (value == null) {
                        remove("team_id")
                    } else {
                        putInt("team_id", value)
                    }
                }
                .apply()
        }

    var islandOffsetX: Int
        get() = preferences.getInt("island_offset_x", 0)
        set(value) {
            preferences.edit().putInt("island_offset_x", value).apply()
        }

    var islandOffsetY: Int
        get() = preferences.getInt("island_offset_y", 0)
        set(value) {
            preferences.edit().putInt("island_offset_y", value).apply()
        }

    var islandWidthAdjust: Int
        get() = preferences.getInt("island_width_adjust", 0)
        set(value) {
            preferences.edit().putInt("island_width_adjust", value).apply()
        }

    var islandHeightAdjust: Int
        get() = preferences.getInt("island_height_adjust", 0)
        set(value) {
            preferences.edit().putInt("island_height_adjust", value).apply()
        }

    var cameraSide: CameraSide
        get() = runCatching {
            CameraSide.valueOf(preferences.getString("camera_side", null) ?: "CENTER")
        }.getOrDefault(CameraSide.CENTER)
        set(value) {
            preferences.edit().putString("camera_side", value.name).apply()
        }

    var displayMode: DisplayMode
        get() = runCatching {
            DisplayMode.valueOf(preferences.getString("display_mode", null) ?: "ISLAND")
        }.getOrDefault(DisplayMode.ISLAND)
        set(value) {
            preferences.edit().putString("display_mode", value.name).apply()
        }

    fun clearLeague() {
        preferences.edit()
            .remove("league_id")
            .remove("season")
            .remove("team_id")
            .apply()
    }
}