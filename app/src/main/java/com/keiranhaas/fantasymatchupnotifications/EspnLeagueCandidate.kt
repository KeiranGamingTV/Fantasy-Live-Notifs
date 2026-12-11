package com.keiranhaas.fantasymatchupnotifications

/**
 * Non-sensitive league information discovered from ESPN's authenticated Fantasy UI.
 * No ESPN credentials are stored in this object.
 */
data class EspnLeagueCandidate(
    val leagueId: Long,
    val season: Int
)
