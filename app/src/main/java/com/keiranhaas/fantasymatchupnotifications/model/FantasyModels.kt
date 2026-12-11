package com.keiranhaas.fantasymatchupnotifications.model

data class FantasySnapshot(
    val leagueId: Long,
    val season: Int,
    val matchupPeriod: Int,
    val scoringPeriod: Int,
    val leagueName: String,
    val myTeamId: Int,
    val myTeamName: String,
    val myTeamAbbrev: String,
    val opponentTeamId: Int,
    val opponentTeamName: String,
    val opponentTeamAbbrev: String,
    val myScore: Double,
    val opponentScore: Double,
    val myProjectedScore: Double,
    val opponentProjectedScore: Double,
    val winner: String,
    val updatedAt: Long = System.currentTimeMillis()
)