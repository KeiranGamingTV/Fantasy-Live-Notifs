package com.keiranhaas.fantasymatchupnotifications

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.app.Activity
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.keiranhaas.fantasymatchupnotifications.model.FantasySnapshot
import com.keiranhaas.fantasymatchupnotifications.ui.theme.FantasyLiveNotifsTheme
import org.json.JSONArray

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            FantasyLiveNotifsTheme {
                FantasyLiveNotifsApp()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FantasyLiveNotifsApp(
    viewModel: FantasyViewModel = viewModel()
) {
    val context = LocalContext.current

    val snapshot by viewModel.snapshot.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val leagueOptions by viewModel.leagueOptions.collectAsStateWithLifecycle()

    var liveTracking by remember { mutableStateOf(false) }
    var startAfterPermission by remember { mutableStateOf(false) }

    val loginLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data

        if (result.resultCode != Activity.RESULT_OK) {
            data?.getStringExtra(EspnLoginActivity.EXTRA_ERROR)?.let(viewModel::reportError)
            return@rememberLauncherForActivityResult
        }

        val encoded = data?.getStringExtra(EspnLoginActivity.EXTRA_LEAGUES)
            ?: return@rememberLauncherForActivityResult

        viewModel.discoverAndConnect(parseCandidates(encoded))
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && startAfterPermission) {
            startAfterPermission = false
            LiveScoreService.start(context)
            liveTracking = true
        }
    }

    LaunchedEffect(Unit) {
        viewModel.refresh()
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Fantasy Live Notifs") })
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (!viewModel.isEspnConnected()) {
                ConnectionCard(
                    onConnect = {
                        loginLauncher.launch(
                            Intent(context, EspnLoginActivity::class.java)
                        )
                    }
                )
            } else if (snapshot == null && leagueOptions.isEmpty()) {
                LeagueDiscoveryCard(
                    loading = loading,
                    onFindLeague = {
                        loginLauncher.launch(
                            Intent(context, EspnLoginActivity::class.java)
                                .putExtra(EspnLoginActivity.EXTRA_DISCOVERY_ONLY, true)
                        )
                    }
                )
            } else {
                if (leagueOptions.isNotEmpty()) {
                    LeagueSelectionCard(
                        options = leagueOptions,
                        loading = loading,
                        onSelect = viewModel::selectLeague
                    )
                }

                snapshot?.let { MatchupCard(it) }

                if (error != null) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        )
                    ) {
                        Text(
                            text = error ?: "",
                            modifier = Modifier.padding(16.dp),
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }

                if (snapshot != null) {
                    LiveTrackingCard(
                        liveTracking = liveTracking,
                        onChanged = { enabled ->
                            if (!enabled) {
                                LiveScoreService.stop(context)
                                liveTracking = false
                            } else if (
                                Build.VERSION.SDK_INT >= 33 &&
                                ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.POST_NOTIFICATIONS
                                ) != PackageManager.PERMISSION_GRANTED
                            ) {
                                startAfterPermission = true
                                notificationPermissionLauncher.launch(
                                    Manifest.permission.POST_NOTIFICATIONS
                                )
                            } else {
                                LiveScoreService.start(context)
                                liveTracking = true
                            }
                        }
                    )
                }

                OutlinedButton(
                    onClick = {
                        LiveScoreService.stop(context)
                        viewModel.disconnectEspn()
                        liveTracking = false
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Disconnect ESPN")
                }
            }

            if (error != null && snapshot == null && leagueOptions.isEmpty()) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    )
                ) {
                    Text(
                        text = error ?: "",
                        modifier = Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }
    }
}

@Composable
private fun ConnectionCard(onConnect: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Connect ESPN",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                "Sign in using ESPN's own login page. Fantasy Live Notifs never asks you to type or give us your ESPN password. Your Fantasy league is detected automatically after you sign in."
            )
            Button(
                onClick = onConnect,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Connect ESPN")
            }
        }
    }
}

@Composable
private fun LeagueDiscoveryCard(
    loading: Boolean,
    onFindLeague: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Find Your Fantasy League",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                "Your ESPN connection is ready. We'll look at your authenticated ESPN Fantasy page and find the leagues that belong to your account. No league URL or ID is required."
            )
            Button(
                onClick = onFindLeague,
                enabled = !loading,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (loading) "Finding League…" else "Find My League")
            }
        }
    }
}

@Composable
private fun LeagueSelectionCard(
    options: List<FantasyLeagueOption>,
    loading: Boolean,
    onSelect: (FantasyLeagueOption) -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Choose Your League",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text("ESPN has more than one league associated with this account.")

            options.forEach { option ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            option.leagueName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text("${option.teamName} • ${option.season} season")
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = { onSelect(option) },
                            enabled = !loading,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (loading) "Loading…" else "Use This League")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveTrackingCard(
    liveTracking: Boolean,
    onChanged: (Boolean) -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Live score overlay",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "Keep your matchup score updated in the Dynamic Island-style overlay."
                )
            }

            Spacer(Modifier.width(12.dp))
            Switch(checked = liveTracking, onCheckedChange = onChanged)
        }
    }
}

@Composable
private fun MatchupCard(snapshot: FantasySnapshot) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                snapshot.leagueName,
                style = MaterialTheme.typography.titleMedium
            )
            Text("Week ${snapshot.matchupPeriod}")
            Divider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(snapshot.myTeamAbbrev, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        formatScore(snapshot.myScore),
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold
                    )
                }

                Text("—", style = MaterialTheme.typography.headlineMedium)

                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(snapshot.opponentTeamAbbrev, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        formatScore(snapshot.opponentScore),
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Divider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Projected")
                Text(
                    "${formatScore(snapshot.myProjectedScore)} • " +
                            formatScore(snapshot.opponentProjectedScore)
                )
            }
        }
    }
}

private fun parseCandidates(encoded: String): List<EspnLeagueCandidate> {
    return runCatching {
        val array = JSONArray(encoded)
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val leagueId = item.optLong("leagueId", 0L)
                val season = item.optInt("season", 0)
                if (leagueId > 0 && season in 2020..2100) {
                    add(EspnLeagueCandidate(leagueId, season))
                }
            }
        }.distinctBy { "${it.season}:${it.leagueId}" }
    }.getOrElse { emptyList() }
}

private fun formatScore(score: Double): String {
    return if (score % 1.0 == 0.0) {
        score.toInt().toString()
    } else {
        "%.2f".format(score)
    }
}
