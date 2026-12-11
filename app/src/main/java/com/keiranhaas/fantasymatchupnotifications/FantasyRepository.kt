package com.keiranhaas.fantasymatchupnotifications

import com.keiranhaas.fantasymatchupnotifications.model.FantasySnapshot
import org.json.JSONArray
import org.json.JSONObject

class FantasyRepository(
    private val api: EspnApiClient,
    private val sessionStore: SecureSessionStore
) {

    fun resolveLeague(
        candidate: EspnLeagueCandidate
    ): FantasyLeagueOption? {

        val root = api.getLeague(
            season = candidate.season,
            leagueId = candidate.leagueId
        )

        val teams = root.optJSONArray("teams") ?: return null
        val myTeamId = findTeamForSession(teams) ?: return null
        val myTeam = findTeam(teams, myTeamId) ?: return null

        val leagueName = root.optJSONObject("settings")
            ?.optString("name", "Fantasy League")
            ?.takeIf { it.isNotBlank() }
            ?: "Fantasy League"

        return FantasyLeagueOption(
            leagueId = candidate.leagueId,
            season = candidate.season,
            leagueName = leagueName,
            teamId = myTeamId,
            teamName = teamName(myTeam)
        )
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
        val teams = root.optJSONArray("teams")
            ?: throw Exception("ESPN did not return any teams.")

        val matchupPeriod =
            status?.optInt(
                "currentMatchupPeriod",
                root.optInt("scoringPeriodId", 1)
            )
                ?: root.optInt(
                    "scoringPeriodId",
                    1
                )

        val scoringPeriod =
            root.optInt(
                "scoringPeriodId",
                matchupPeriod
            )

        val myTeamId =
            preferredTeamId
                ?: findTeamForSession(
                    teams
                )
                ?: throw Exception(
                    "Fantasy Live Notifs could not match your ESPN account to a team in this league."
                )

        val myTeam = findTeam(
            teams,
            myTeamId
        )
            ?: throw Exception(
                "Your ESPN team could not be found."
            )

        val schedule =
            root.optJSONArray("schedule")
                ?: throw Exception(
                    "ESPN did not return the matchup schedule."
                )

        val matchup = findMatchup(
            schedule = schedule,
            teamId = myTeamId,
            matchupPeriod = matchupPeriod
        )
            ?: throw Exception(
                "Your current matchup could not be found."
            )

        val home = matchup.optJSONObject("home")
        val away = matchup.optJSONObject("away")

        val isHome =
            home?.optInt("teamId", -1) == myTeamId

        val mine =
            if (isHome) home else away

        val opponent =
            if (isHome) away else home

        if (mine == null || opponent == null) {
            throw Exception(
                "ESPN returned an incomplete matchup."
            )
        }

        val opponentTeamId =
            opponent.optInt(
                "teamId",
                -1
            )

        val opponentTeam =
            findTeam(
                teams,
                opponentTeamId
            )

        val myScore =
            liveScore(mine)

        val opponentScore =
            liveScore(opponent)

        val myProjected =
            projectedScore(mine)

        val opponentProjected =
            projectedScore(opponent)

        return FantasySnapshot(
            leagueId = leagueId,
            season = season,
            matchupPeriod = matchupPeriod,
            scoringPeriod = scoringPeriod,
            leagueName = root.optJSONObject("settings")
                ?.optString(
                    "name",
                    "Fantasy League"
                )
                ?: "Fantasy League",
            myTeamId = myTeamId,
            myTeamName = teamName(myTeam),
            myTeamAbbrev = myTeam.optString(
                "abbrev",
                "YOU"
            ),
            opponentTeamId = opponentTeamId,
            opponentTeamName =
                opponentTeam?.let(::teamName)
                    ?: "Opponent",
            opponentTeamAbbrev =
                opponentTeam?.optString(
                    "abbrev",
                    "OPP"
                )
                    ?: "OPP",
            myScore = myScore,
            opponentScore = opponentScore,
            myProjectedScore = myProjected,
            opponentProjectedScore = opponentProjected,
            winner = matchup.optString(
                "winner",
                "UNDECIDED"
            )
        )
    }

    private fun findTeamForSession(
        teams: JSONArray
    ): Int? {

        val session = sessionStore.getSession()
            ?: return null

        val normalizedSwid =
            normalizeSwid(session.swid)

        for (index in 0 until teams.length()) {
            val team = teams.optJSONObject(index)
                ?: continue

            val owners =
                team.optJSONArray("owners")
                    ?: continue

            for (ownerIndex in 0 until owners.length()) {
                val owner =
                    owners.optString(
                        ownerIndex,
                        ""
                    )

                if (
                    normalizeSwid(owner) ==
                    normalizedSwid
                ) {
                    return team.optInt(
                        "id",
                        -1
                    ).takeIf { it > 0 }
                }
            }
        }

        return null
    }

    private fun normalizeSwid(
        value: String
    ): String {
        return value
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