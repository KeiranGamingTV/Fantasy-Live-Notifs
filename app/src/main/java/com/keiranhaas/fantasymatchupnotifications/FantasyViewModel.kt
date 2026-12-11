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

    companion object {
        private const val MAX_CANDIDATES = 15
    }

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

    fun isEspnConnected(): Boolean = sessionStore.isConnected()

    fun discoverLeagues() {
        if (_loading.value) return

        if (!sessionStore.isConnected()) {
            _error.value = "Connect ESPN first."
            return
        }

        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            _leagueOptions.value = emptyList()

            try {
                val options = withContext(Dispatchers.IO) {
                    resolveCandidates(repository.discoverLeagueCandidates())
                }

                when {
                    options.isEmpty() -> {
                        _error.value =
                            "No ESPN Fantasy Football leagues were found for this account. " +
                                    "If you just joined a league, wait a minute and tap Find My League again."
                    }

                    options.size == 1 -> loadLeague(options.first())

                    else -> _leagueOptions.value = options
                }
            } catch (exception: Exception) {
                handleFailure(exception, "Couldn't load your ESPN Fantasy leagues.")
            } finally {
                _loading.value = false
            }
        }
    }

    fun selectLeague(option: FantasyLeagueOption) {
        if (_loading.value) return

        viewModelScope.launch {
            _loading.value = true
            _error.value = null

            try {
                loadLeague(option)
            } catch (exception: Exception) {
                handleFailure(exception, "Couldn't load the selected league.")
            } finally {
                _loading.value = false
            }
        }
    }

    fun refresh() {
        val leagueId = prefs.leagueId ?: return
        val season = prefs.season ?: return
        val teamId = prefs.teamId

        if (_loading.value) return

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
                handleFailure(exception, "Couldn't refresh your matchup.")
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

    private suspend fun loadLeague(option: FantasyLeagueOption) {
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
    }

    private fun resolveCandidates(
        candidates: List<EspnLeagueCandidate>
    ): List<FantasyLeagueOption> {
        return candidates
            .distinctBy { "${it.season}:${it.leagueId}" }
            .take(MAX_CANDIDATES)
            .flatMap { candidate ->
                runCatching { repository.resolveLeague(candidate) }.getOrDefault(emptyList())
            }
    }

    private fun handleFailure(exception: Exception, fallback: String) {
        when {
            exception is EspnApiException && exception.isAuthFailure -> {
                sessionStore.clear()
                prefs.clearLeague()
                _snapshot.value = null
                _leagueOptions.value = emptyList()
                _error.value = "Your ESPN sign-in has expired. Tap Connect ESPN to sign in again."
            }

            exception is EspnNetworkException -> {
                _error.value = "$fallback Check your internet connection and try again."
            }

            else -> {
                _error.value = exception.message?.let { "$fallback $it" } ?: fallback
            }
        }
    }
}