package com.keiranhaas.fantasymatchupnotifications

import com.keiranhaas.fantasymatchupnotifications.model.BracketType
import com.keiranhaas.fantasymatchupnotifications.model.FantasySnapshot
import com.keiranhaas.fantasymatchupnotifications.model.MatchupResult
import com.keiranhaas.fantasymatchupnotifications.model.MatchupState
import org.json.JSONArray
import org.json.JSONObject

class FantasyRepository(
    private val api: EspnApiClient,
    private val sessionStore: SecureSessionStore
) {

    fun resolveLeague(
        candidate: EspnLeagueCandidate
    ): List<FantasyLeagueOption> {

        val root = api.getLeague(
            season = candidate.season,
            leagueId = candidate.leagueId
        )

        val teams = root.optJSONArray("teams") ?: return emptyList()

        val leagueName = root.optJSONObject("settings")
            ?.optString("name", "Fantasy League")
            ?.takeIf { it.isNotBlank() }
            ?: "Fantasy League"

        return findTeamsForSession(teams).mapNotNull { teamId ->
            val team = findTeam(teams, teamId) ?: return@mapNotNull null

            FantasyLeagueOption(
                leagueId = candidate.leagueId,
                season = candidate.season,
                leagueName = leagueName,
                teamId = teamId,
                teamName = teamName(team)
            )
        }
    }

    fun discoverLeagueCandidates(): List<EspnLeagueCandidate> {
        val profile = api.getFanProfile()
        val preferences = profile.optJSONArray("preferences") ?: return emptyList()
        val latestSeasonByLeague = linkedMapOf<Long, Int>()

        for (index in 0 until preferences.length()) {
            val entry = preferences.optJSONObject(index)
                ?.optJSONObject("metaData")
                ?.optJSONObject("entry")
                ?: continue

            if (!isFootballEntry(entry)) continue

            val season = entry.optInt("seasonId", 0)
            if (season !in 2018..2100) continue

            val groups = entry.optJSONArray("groups") ?: continue

            for (groupIndex in 0 until groups.length()) {
                val leagueId = groups.optJSONObject(groupIndex)
                    ?.optLong("groupId", 0L)
                    ?: 0L

                if (leagueId <= 0L) continue

                val known = latestSeasonByLeague[leagueId]
                if (known == null || season > known) {
                    latestSeasonByLeague[leagueId] = season
                }
            }
        }

        return latestSeasonByLeague.entries
            .take(15)
            .map { EspnLeagueCandidate(leagueId = it.key, season = it.value) }
    }

    private fun isFootballEntry(entry: JSONObject): Boolean {
        val abbrev = entry.optString("abbrev", "")
        val gameId = entry.optInt("gameId", -1)

        return when {
            abbrev.isNotBlank() -> abbrev.equals("FFL", ignoreCase = true)
            gameId != -1 -> gameId == 1
            else -> true
        }
    }

    fun fetchSnapshot(
        season: Int,
        leagueId: Long,
        preferredTeamId: Int? = null
    ): FantasySnapshot {

        val root = api.getLeague(
            season = season,
            leagueId = leagueId
        )

        val status = root.optJSONObject("status")
        val settings = root.optJSONObject("settings")
        val teams = root.optJSONArray("teams")
            ?: throw Exception("ESPN did not return any teams.")

        val scoringPeriod = root.optInt("scoringPeriodId", 1)
        val matchupPeriod = status?.optInt("currentMatchupPeriod", scoringPeriod) ?: scoringPeriod
        val seasonActive = status?.optBoolean("isActive", true) ?: true

        val regularSeasonPeriods = settings
            ?.optJSONObject("scheduleSettings")
            ?.optInt("matchupPeriodCount", 0)
            ?: 0

        val inPlayoffs = regularSeasonPeriods in 1 until matchupPeriod
        val playoffRound = if (inPlayoffs) matchupPeriod - regularSeasonPeriods else 0

        val leagueName = settings
            ?.optString("name", "Fantasy League")
            ?.takeIf { it.isNotBlank() }
            ?: "Fantasy League"

        val ownedTeamIds = findTeamsForSession(teams)

        val myTeamId = when {
            ownedTeamIds.isEmpty() -> throw Exception(
                "Your ESPN account doesn't own a team in this league. Tap Find My League to choose again."
            )

            preferredTeamId != null -> preferredTeamId.takeIf { it in ownedTeamIds }
                ?: throw Exception(
                    "Your saved team is no longer linked to your ESPN account. Tap Find My League to choose again."
                )

            ownedTeamIds.size == 1 -> ownedTeamIds.first()

            else -> throw Exception(
                "Your ESPN account owns more than one team in this league. Tap Find My League to choose one."
            )
        }

        val myTeam = findTeam(teams, myTeamId)
            ?: throw Exception("Your ESPN team could not be found.")

        val schedule = root.optJSONArray("schedule")
            ?: throw Exception("ESPN did not return the matchup schedule.")

        val matchup = findMatchup(
            schedule = schedule,
            teamId = myTeamId,
            matchupPeriod = matchupPeriod
        )

        if (matchup == null) {
            return FantasySnapshot(
                leagueId = leagueId,
                season = season,
                matchupPeriod = matchupPeriod,
                scoringPeriod = scoringPeriod,
                leagueName = leagueName,
                myTeamId = myTeamId,
                myTeamName = teamName(myTeam),
                myTeamAbbrev = myTeam.optString("abbrev", "YOU"),
                opponentTeamId = -1,
                opponentTeamName = "",
                opponentTeamAbbrev = "",
                myScore = 0.0,
                opponentScore = 0.0,
                myProjectedScore = 0.0,
                opponentProjectedScore = 0.0,
                winner = "UNDECIDED",
                state = if (seasonActive) MatchupState.NO_MATCHUP else MatchupState.SEASON_OVER,
                bracket = if (inPlayoffs) BracketType.PLAYOFFS else BracketType.REGULAR,
                playoffRound = playoffRound,
                myLogoUrl = myTeam.optString("logo", "")
            )
        }

        val home = matchup.optJSONObject("home")
        val away = matchup.optJSONObject("away")

        val isHome = home?.optInt("teamId", -1) == myTeamId
        val mine = (if (isHome) home else away)
            ?: throw Exception("ESPN returned an incomplete matchup.")
        val opponent = if (isHome) away else home

        val bracket = when (matchup.optString("playoffTierType", "NONE")) {
            "NONE", "" -> if (inPlayoffs) BracketType.PLAYOFFS else BracketType.REGULAR
            "WINNERS_BRACKET" -> BracketType.PLAYOFFS
            else -> BracketType.CONSOLATION
        }

        val opponentTeamId = opponent?.optInt("teamId", -1) ?: -1
        val opponentTeam = if (opponentTeamId > 0) findTeam(teams, opponentTeamId) else null

        val myScore = liveScore(mine)
        val opponentScore = opponent?.let(::liveScore) ?: 0.0

        val winner = matchup.optString("winner", "UNDECIDED")

        val result = when (winner) {
            "TIE" -> MatchupResult.TIED
            "HOME" -> if (isHome) MatchupResult.WON else MatchupResult.LOST
            "AWAY" -> if (isHome) MatchupResult.LOST else MatchupResult.WON
            else -> MatchupResult.NONE
        }

        val state = when {
            opponent == null || opponentTeamId <= 0 -> MatchupState.BYE
            !seasonActive -> MatchupState.SEASON_OVER
            result != MatchupResult.NONE -> MatchupState.FINAL
            myScore != 0.0 || opponentScore != 0.0 -> MatchupState.LIVE
            else -> MatchupState.PREGAME
        }

        return FantasySnapshot(
            leagueId = leagueId,
            season = season,
            matchupPeriod = matchupPeriod,
            scoringPeriod = scoringPeriod,
            leagueName = leagueName,
            myTeamId = myTeamId,
            myTeamName = teamName(myTeam),
            myTeamAbbrev = myTeam.optString("abbrev", "YOU"),
            opponentTeamId = opponentTeamId,
            opponentTeamName = opponentTeam?.let(::teamName) ?: "",
            opponentTeamAbbrev = opponentTeam?.optString("abbrev", "OPP") ?: "",
            myScore = myScore,
            opponentScore = opponentScore,
            myProjectedScore = projectedScore(mine),
            opponentProjectedScore = opponent?.let(::projectedScore) ?: 0.0,
            winner = winner,
            state = state,
            result = result,
            bracket = bracket,
            playoffRound = playoffRound,
            myLogoUrl = myTeam.optString("logo", ""),
            opponentLogoUrl = opponentTeam?.optString("logo", "") ?: ""
        )
    }

    private fun findTeamsForSession(
        teams: JSONArray
    ): List<Int> {

        val session = sessionStore.getSession() ?: return emptyList()
        val normalizedSwid = normalizeSwid(session.swid)
        if (normalizedSwid.isEmpty()) return emptyList()

        val owned = mutableListOf<Int>()

        for (index in 0 until teams.length()) {
            val team = teams.optJSONObject(index) ?: continue
            val teamId = team.optInt("id", -1)
            if (teamId <= 0) continue

            val owners = team.optJSONArray("owners") ?: continue

            for (ownerIndex in 0 until owners.length()) {
                if (normalizeSwid(owners.optString(ownerIndex, "")) == normalizedSwid) {
                    owned += teamId
                    break
                }
            }
        }

        return owned.distinct()
    }

    private fun normalizeSwid(
        value: String
    ): String {
        return value
            .trim()
            .removePrefix("{")
            .removeSuffix("}")
            .trim()
            .lowercase()
    }

    private fun findTeam(
        teams: JSONArray,
        teamId: Int
    ): JSONObject? {

        for (index in 0 until teams.length()) {
            val team =
                teams.optJSONObject(index)
                    ?: continue

            if (
                team.optInt(
                    "id",
                    -1
                ) == teamId
            ) {
                return team
            }
        }

        return null
    }

    private fun findMatchup(
        schedule: JSONArray,
        teamId: Int,
        matchupPeriod: Int
    ): JSONObject? {

        for (index in 0 until schedule.length()) {
            val matchup =
                schedule.optJSONObject(index)
                    ?: continue

            if (
                matchup.optInt(
                    "matchupPeriodId",
                    -1
                ) != matchupPeriod
            ) {
                continue
            }

            val home =
                matchup.optJSONObject("home")

            val away =
                matchup.optJSONObject("away")

            if (
                home?.optInt(
                    "teamId",
                    -1
                ) == teamId ||
                away?.optInt(
                    "teamId",
                    -1
                ) == teamId
            ) {
                return matchup
            }
        }

        return null
    }

    private fun liveScore(
        team: JSONObject
    ): Double {

        val live =
            team.optDouble(
                "totalPointsLive",
                Double.NaN
            )

        if (!live.isNaN()) {
            return live
        }

        return team.optDouble(
            "totalPoints",
            0.0
        )
    }

    private fun projectedScore(
        team: JSONObject
    ): Double {

        val projected =
            team.optDouble(
                "totalProjectedPointsLive",
                Double.NaN
            )

        if (!projected.isNaN()) {
            return projected
        }

        return liveScore(team)
    }

    private fun teamName(
        team: JSONObject
    ): String {

        val name =
            team.optString(
                "name",
                ""
            )

        if (name.isNotBlank()) {
            return name
        }

        val location =
            team.optString(
                "location",
                ""
            )

        val nickname =
            team.optString(
                "nickname",
                ""
            )

        return listOf(
            location,
            nickname
        )
            .filter {
                it.isNotBlank()
            }
            .joinToString(" ")
            .ifBlank {
                "Team"
            }
    }
}