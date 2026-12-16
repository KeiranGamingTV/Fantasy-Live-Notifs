package com.keiranhaas.fantasymatchupnotifications

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.app.Activity
import android.os.Build
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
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
import androidx.compose.material3.HorizontalDivider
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.keiranhaas.fantasymatchupnotifications.model.FantasySnapshot
import com.keiranhaas.fantasymatchupnotifications.ui.theme.FantasyLiveNotifsTheme
import com.keiranhaas.fantasymatchupnotifications.model.periodLabel
import com.keiranhaas.fantasymatchupnotifications.model.statusLabel
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.Slider
import androidx.compose.runtime.mutableIntStateOf
import kotlin.math.roundToInt
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import android.app.NotificationManager
import android.content.Context
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        IslandState.setDisplayMode(AppPrefs(this).displayMode)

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

    val liveTracking by IslandState.trackingActive.collectAsStateWithLifecycle()
    val displayMode by IslandState.displayMode.collectAsStateWithLifecycle()
    var islandEnabled by remember { mutableStateOf(IslandState.isServiceEnabled(context)) }
    var startAfterPermission by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        islandEnabled = IslandState.isServiceEnabled(context)
    }

    val loginLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.discoverLeagues()
        } else {
            result.data?.getStringExtra(EspnLoginActivity.EXTRA_ERROR)?.let(viewModel::reportError)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        if (startAfterPermission) {
            startAfterPermission = false
            LiveScoreService.start(context)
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
                .verticalScroll(rememberScrollState())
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
                    onFindLeague = { viewModel.discoverLeagues() }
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

                if (snapshot != null && !islandEnabled && displayMode == DisplayMode.ISLAND) {
                    IslandSetupCard(
                        onOpenAccessibility = {
                            context.startActivity(
                                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        },
                        onOpenAppInfo = {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:${context.packageName}")
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    )
                }

                if (snapshot != null) {
                    LiveTrackingCard(
                        liveTracking = liveTracking,
                        onChanged = { enabled ->
                            if (!enabled) {
                                LiveScoreService.stop(context)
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
                            }
                        }
                    )

                    DisplayModeCard(
                        displayMode = displayMode,
                        onSelect = {
                            AppPrefs(context).displayMode = it
                            IslandState.setDisplayMode(it)
                        }
                    )

                    if (displayMode == DisplayMode.ISLAND) {
                        IslandSettingsCard(liveTracking = liveTracking)
                    }
                }

                OutlinedButton(
                    onClick = {
                        LiveScoreService.stop(context)
                        viewModel.disconnectEspn()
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
                    "Live Dynamic Island",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "Show your live matchup. Choose below whether it appears in the island around your camera or as a live notification."
                )
            }

            Spacer(Modifier.width(12.dp))
            Switch(checked = liveTracking, onCheckedChange = onChanged)
        }
    }
}

@Composable
private fun IslandSetupCard(
    onOpenAccessibility: () -> Unit,
    onOpenAppInfo: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Turn On the Dynamic Island",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                "Android only lets the island sit over the status bar through an accessibility service. " +
                        "It only draws the island and never reads your screen. " +
                        "Open Accessibility, choose Fantasy Live Notifs Dynamic Island, and turn it on."
            )
            Button(
                onClick = onOpenAccessibility,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Open Accessibility Settings")
            }
            Text(
                "If Android says the setting is restricted, open App Info, tap the ⋮ menu, choose Allow restricted settings, then try again.",
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedButton(
                onClick = onOpenAppInfo,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Open App Info")
            }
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
            Text(snapshot.periodLabel())
            HorizontalDivider()

            if (snapshot.hasOpponent) {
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

                Text(
                    snapshot.statusLabel(),
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                    fontWeight = FontWeight.Bold
                )

                HorizontalDivider()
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
            } else {
                Text(
                    snapshot.myTeamName,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    snapshot.statusLabel(),
                    style = MaterialTheme.typography.headlineSmall
                )
            }
        }
    }
}

private fun formatScore(score: Double): String {
    return if (score % 1.0 == 0.0) {
        score.toInt().toString()
    } else {
        "%.2f".format(score)
    }
}

@Composable
private fun IslandSettingsCard(liveTracking: Boolean) {
    val context = LocalContext.current
    val prefs = remember { AppPrefs(context) }
    val preview by IslandState.alignPreview.collectAsStateWithLifecycle()
    val logoStatus by LogoLoader.status.collectAsStateWithLifecycle()

    var offsetX by remember { mutableIntStateOf(prefs.islandOffsetX) }
    var offsetY by remember { mutableIntStateOf(prefs.islandOffsetY) }
    var widthAdjust by remember { mutableIntStateOf(prefs.islandWidthAdjust) }
    var heightAdjust by remember { mutableIntStateOf(prefs.islandHeightAdjust) }
    var cameraSide by remember { mutableStateOf(prefs.cameraSide) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Island Settings",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Align with camera", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Shrinks the island to its camera circle with a red outline. Needs Live Dynamic Island turned on.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = preview,
                    enabled = liveTracking,
                    onCheckedChange = { IslandState.setAlignPreview(it) }
                )
            }

            Text("Camera position", style = MaterialTheme.typography.titleMedium)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    CameraSide.LEFT to "Left",
                    CameraSide.CENTER to "Center",
                    CameraSide.RIGHT to "Right"
                ).forEach { (option, label) ->
                    val choose = {
                        cameraSide = option
                        prefs.cameraSide = option
                        IslandState.notifyLayoutChanged()
                    }
                    if (cameraSide == option) {
                        Button(onClick = choose, modifier = Modifier.weight(1f)) { Text(label) }
                    } else {
                        OutlinedButton(onClick = choose, modifier = Modifier.weight(1f)) {
                            Text(label)
                        }
                    }
                }
            }

            HorizontalDivider()
            Text("Size", style = MaterialTheme.typography.titleMedium)

            AdjustRow("Width", widthAdjust) {
                widthAdjust = it
                prefs.islandWidthAdjust = it
                IslandState.notifyLayoutChanged()
            }
            AdjustRow("Height", heightAdjust) {
                heightAdjust = it
                prefs.islandHeightAdjust = it
                IslandState.notifyLayoutChanged()
            }

            HorizontalDivider()
            Text("Position", style = MaterialTheme.typography.titleMedium)

            AdjustRow("Horizontal position (left / right)", offsetX) {
                offsetX = it
                prefs.islandOffsetX = it
                IslandState.notifyLayoutChanged()
            }
            AdjustRow("Vertical position (up / down)", offsetY) {
                offsetY = it
                prefs.islandOffsetY = it
                IslandState.notifyLayoutChanged()
            }

            OutlinedButton(
                onClick = {
                    offsetX = 0
                    offsetY = 0
                    widthAdjust = 0
                    heightAdjust = 0
                    prefs.islandOffsetX = 0
                    prefs.islandOffsetY = 0
                    prefs.islandWidthAdjust = 0
                    prefs.islandHeightAdjust = 0
                    IslandState.notifyLayoutChanged()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Reset to default")
            }

            if (logoStatus.isNotEmpty()) {
                Text(
                    "Team logos: $logoStatus",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
private fun AdjustRow(
    label: String,
    value: Int,
    onChange: (Int) -> Unit
) {
    val limit = 40

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.titleSmall)
                Text("$value px", style = MaterialTheme.typography.bodySmall)
            }
            OutlinedButton(onClick = { onChange((value - 1).coerceIn(-limit, limit)) }) {
                Text("−")
            }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { onChange((value + 1).coerceIn(-limit, limit)) }) {
                Text("+")
            }
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.roundToInt().coerceIn(-limit, limit)) },
            valueRange = -limit.toFloat()..limit.toFloat(),
            steps = limit * 2 - 1
        )
    }
}

private fun canPostLiveUpdates(context: Context): Boolean {
    return Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA &&
            context.getSystemService(NotificationManager::class.java)
                .canPostPromotedNotifications()
}

@Composable
private fun DisplayModeCard(
    displayMode: DisplayMode,
    onSelect: (DisplayMode) -> Unit
) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(canPostLiveUpdates(context)) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        allowed = canPostLiveUpdates(context)
    }

    var promotion by remember { mutableStateOf("") }

    LaunchedEffect(displayMode) {
        val helper = NotificationHelper(context)
        while (true) {
            promotion = helper.promotionStatus()
            delay(2000)
        }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Where to show scores",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    DisplayMode.ISLAND to "Island",
                    DisplayMode.LIVE_UPDATE to "Live",
                    DisplayMode.LIVE_METRICS to "Scoreboard"
                ).forEach { (option, label) ->
                    if (displayMode == option) {
                        Button(
                            onClick = { onSelect(option) },
                            modifier = Modifier.weight(1f)
                        ) { Text(label) }
                    } else {
                        OutlinedButton(
                            onClick = { onSelect(option) },
                            modifier = Modifier.weight(1f)
                        ) { Text(label) }
                    }
                }
            }

            if (displayMode != DisplayMode.ISLAND) {
                if (displayMode == DisplayMode.LIVE_METRICS && Build.VERSION.SDK_INT < 37) {
                    Text(
                        "The scoreboard layout needs Android 17. You'll get the standard Live notification instead.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) {
                    Text(
                        "Live notifications need Android 16 or newer. You'll get a regular notification instead.",
                        style = MaterialTheme.typography.bodySmall
                    )
                } else if (!allowed) {
                    Text(
                        "Android has Live notifications turned off for this app.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Button(
                        onClick = {
                            val promoted = Intent("android.settings.MANAGE_APP_PROMOTED_NOTIFICATIONS")
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            try {
                                context.startActivity(promoted)
                            } catch (_: Exception) {
                                context.startActivity(
                                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Allow Live notifications")
                    }
                } else {
                    Text(
                        "Your score shows as a chip in the status bar and at the top of your notifications.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                Text(
                    "Status: $promotion",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}