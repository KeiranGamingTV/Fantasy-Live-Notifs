package com.keiranhaas.fantasymatchupnotifications.model

import java.util.Locale
import kotlin.math.abs

enum class MatchupState { PREGAME, LIVE, FINAL, BYE, NO_MATCHUP, SEASON_OVER }

enum class MatchupResult { NONE, WON, LOST, TIED }

enum class BracketType { REGULAR, PLAYOFFS, CONSOLATION }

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
    val state: MatchupState = MatchupState.LIVE,
    val result: MatchupResult = MatchupResult.NONE,
    val bracket: BracketType = BracketType.REGULAR,
    val playoffRound: Int = 0,
    val myLogoUrl: String = "",
    val opponentLogoUrl: String = "",
    val updatedAt: Long = System.currentTimeMillis()
) {
    val hasOpponent: Boolean
        get() = state != MatchupState.BYE &&
                state != MatchupState.NO_MATCHUP &&
                opponentTeamId > 0
}

fun FantasySnapshot.periodLabel(): String {
    return when (bracket) {
        BracketType.REGULAR -> "Week $matchupPeriod"
        BracketType.PLAYOFFS -> if (playoffRound > 0) "Playoffs · Round $playoffRound" else "Playoffs"
        BracketType.CONSOLATION -> if (playoffRound > 0) "Consolation · Round $playoffRound" else "Consolation"
    }
}

fun FantasySnapshot.shortPeriodLabel(): String {
    return when (bracket) {
        BracketType.REGULAR -> "Wk $matchupPeriod"
        BracketType.PLAYOFFS -> if (playoffRound > 0) "Playoffs R$playoffRound" else "Playoffs"
        BracketType.CONSOLATION -> if (playoffRound > 0) "Consolation R$playoffRound" else "Consolation"
    }
}

fun FantasySnapshot.statusLabel(): String {
    val difference = myScore - opponentScore
    return when (state) {
        MatchupState.PREGAME -> "Not started"
        MatchupState.LIVE -> when {
            abs(difference) < 0.005 -> "Tied"
            difference > 0 -> "Leading by ${formatPoints(difference)}"
            else -> "Trailing by ${formatPoints(-difference)}"
        }
        MatchupState.FINAL, MatchupState.SEASON_OVER -> {
            val prefix = if (state == MatchupState.SEASON_OVER) "Season over" else "Final"
            when (result) {
                MatchupResult.WON -> "$prefix · Won by ${formatPoints(abs(difference))}"
                MatchupResult.LOST -> "$prefix · Lost by ${formatPoints(abs(difference))}"
                MatchupResult.TIED -> "$prefix · Tied"
                MatchupResult.NONE -> prefix
            }
        }
        MatchupState.BYE -> if (bracket == BracketType.PLAYOFFS) "Playoff bye" else "Bye week"
        MatchupState.NO_MATCHUP -> if (bracket == BracketType.REGULAR) "No matchup this week" else "No playoff matchup"
    }
}

fun formatPoints(score: Double): String {
    return if (score % 1.0 == 0.0) {
        score.toLong().toString()
    } else {
        String.format(Locale.US, "%.2f", score)
    }
}