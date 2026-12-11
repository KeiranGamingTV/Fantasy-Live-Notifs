package com.keiranhaas.fantasymatchupnotifications

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.keiranhaas.fantasymatchupnotifications.model.FantasySnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class FantasyViewModel(application: Application) : AndroidViewModel(application) {

    private val sessionStore = SecureSessionStore(application)
    private val prefs = AppPrefs(application)
    private val repository = FantasyRepository(
        api = EspnApiClient(sessionStore),
        sessionStore = sessionStore
    )

    private val _snapshot = MutableStateFlow<FantasySnapshot?>(null)
    val snapshot: StateFlow<FantasySnapshot?> = _snapshot.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _leagueOptions = MutableStateFlow<List<FantasyLeagueOption>>(emptyList())
    val leagueOptions: StateFlow<List<FantasyLeagueOption>> = _leagueOptions.asStateFlow()

    init {
        refresh()
    }

    fun isEspnConnected(): Boolean = sessionStore.isConnected()

    fun currentLeagueId(): Long? = prefs.leagueId

    fun currentSeason(): Int? = prefs.season

    fun discoverAndConnect(candidates: List<EspnLeagueCandidate>) {
        if (candidates.isEmpty()) {
            _error.value = "No ESPN Fantasy leagues were detected."
            return
        }

        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            _leagueOptions.value = emptyList()

            try {
                val options = withContext(Dispatchers.IO) {
                    candidates
                        .distinctBy { "${it.season}:${it.leagueId}" }
                        .mapNotNull { candidate ->
                            runCatching {
                                repository.resolveLeague(candidate)
                            }.getOrNull()
                        }
                }

                when {
                    options.isEmpty() -> {
                        _error.value =
                            "None of the detected ESPN leagues belong to your account."
                    }

                    options.size == 1 -> {
                        selectLeague(options.first())
                    }

                    else -> {
                        _leagueOptions.value = options
                    }
                }
            } catch (exception: Exception) {
                _error.value = exception.message
                    ?: "Unable to find your ESPN Fantasy league."
            } finally {
                _loading.value = false
            }
        }
    }

    fun selectLeague(option: FantasyLeagueOption) {
        viewModelScope.launch {
            _loading.value = true
            _error.value = null

            try {
                val snapshot = withContext(Dispatchers.IO) {
                    repository.fetchSnapshot(
                        season = option.season,
                        leagueId = option.leagueId,
                        preferredTeamId = option.teamId
                    )
                }

                prefs.leagueId = option.leagueId
                prefs.season = option.season
                prefs.teamId = option.teamId
                _snapshot.value = snapshot
                _leagueOptions.value = emptyList()
            } catch (exception: Exception) {
                _error.value = exception.message
                    ?: "Unable to load the selected league."
            } finally {
                _loading.value = false
            }
        }
    }

    fun connectLeague(leagueId: Long, season: Int) {
        viewModelScope.launch {
            _loading.value = true
            _error.value = null

            try {
                val snapshot = withContext(Dispatchers.IO) {
                    repository.fetchSnapshot(
                        season = season,
                        leagueId = leagueId
                    )
                }

                prefs.leagueId = leagueId
                prefs.season = season
                prefs.teamId = snapshot.myTeamId
                _snapshot.value = snapshot
            } catch (exception: Exception) {
                _error.value = exception.message
                    ?: "Unable to connect to the league."
            } finally {
                _loading.value = false
            }
        }
    }

    fun refresh() {
        val leagueId = prefs.leagueId ?: return
        val season = prefs.season ?: return
        val teamId = prefs.teamId

        viewModelScope.launch {
            _loading.value = true
            _error.value = null

            try {
                _snapshot.value = withContext(Dispatchers.IO) {
                    repository.fetchSnapshot(
                        season = season,
                        leagueId = leagueId,
                        preferredTeamId = teamId
                    )
                }
            } catch (exception: Exception) {
                _error.value = exception.message
                    ?: "Unable to refresh matchup."
            } finally {
                _loading.value = false
            }
        }
    }

    fun disconnectEspn() {
        sessionStore.clear()
        prefs.clearLeague()
        _snapshot.value = null
        _leagueOptions.value = emptyList()
        _error.value = null
    }

    fun clearError() {
        _error.value = null
    }

    fun reportError(message: String) {
        _error.value = message
    }
}