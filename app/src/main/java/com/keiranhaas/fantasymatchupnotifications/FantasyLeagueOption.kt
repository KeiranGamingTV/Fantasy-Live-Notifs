package com.keiranhaas.fantasymatchupnotifications

data class FantasyLeagueOption(
    val leagueId: Long,
    val season: Int,
    val leagueName: String,
    val teamId: Int,
    val teamName: String
)
