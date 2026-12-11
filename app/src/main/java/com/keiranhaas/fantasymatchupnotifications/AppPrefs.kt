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

    fun clearLeague() {
        preferences.edit()
            .remove("league_id")
            .remove("season")
            .remove("team_id")
            .apply()
    }
}