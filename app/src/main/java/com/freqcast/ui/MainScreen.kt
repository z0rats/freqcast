package com.freqcast.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.freqcast.R
import com.freqcast.data.RadioBrowserStation
import com.freqcast.data.RadioStation
import com.freqcast.data.RadioStationRepository
import com.freqcast.data.StationBackupJson
import com.freqcast.ui.components.ConnectionErrorToastEffect
import com.freqcast.ui.components.NowPlayingBottomBar
import com.freqcast.ui.components.PlaybackStatus
import com.freqcast.ui.components.RadioBrowserResultCard
import com.freqcast.ui.components.rememberPlaybackPresentation
import com.freqcast.ui.components.rememberRawPlaybackState
import com.freqcast.ui.playback.LaunchPlaybackGate
import com.freqcast.ui.playback.PlaybackCommands
import com.freqcast.ui.playback.PlaybackStateStore
import com.freqcast.ui.playback.SettingsStore
import com.freqcast.ui.playback.controller.PlaybackController
import com.freqcast.ui.playback.controller.ToggleResult
import com.freqcast.ui.playback.controller.rememberPlaybackController
import com.freqcast.ui.playback.resolveLaunchStation
import com.freqcast.ui.playback.shouldStartLaunchPlayback
import com.freqcast.ui.playback.suppressesLaunchPlayback
import com.freqcast.ui.theme.FreqcastTheme
import com.freqcast.ui.theme.Spacing
import com.freqcast.ui.theme.card_border
import com.freqcast.ui.theme.card_surface
import com.freqcast.ui.theme.card_surface_active
import com.freqcast.ui.theme.freqcastGradientBackground
import com.freqcast.ui.theme.glass_accent
import com.freqcast.ui.theme.isWideScreen
import com.freqcast.ui.theme.text_primary
import com.freqcast.ui.theme.text_secondary
import com.freqcast.util.AppShortcuts
import com.freqcast.util.StationNavigator
import com.freqcast.util.StationShare
import com.freqcast.util.isNetworkAvailable
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private var viewModelRef: MainViewModel? = null

    private val addStationLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            if (result.resultCode == RESULT_OK) {
                // Reload stations when returning from AddStationActivity
                viewModelRef?.loadStations()
            }
        }

    private val discoverStationsLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) {
            // DiscoverStationsActivity saves stations as the user browses rather than on a single
            // confirm/result, so always reload rather than gating on a result code.
            viewModelRef?.loadStations()
        }

    private val requestNotificationPermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { _ ->
            // Result handled by system; notification will show if granted
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        requestNotificationPermissionIfNeeded()

        val repository = RadioStationRepository.create(this)
        val viewModelFactory = MainViewModel.provideFactory(repository, SettingsStore(this))

        setContent {
            val playbackController by rememberPlaybackController()
            val coroutineScope = rememberCoroutineScope()
            FreqcastTheme {
                val viewModel: MainViewModel = viewModel(factory = viewModelFactory)
                viewModelRef = viewModel

                // Fresh open (saved state null) always gets a try, even if this process already
                // attempted one: swipe-away often leaves the process alive. Rotation and a restore
                // that already tried do not (ADR-0073).
                val launchOnOpen = savedInstanceState == null || !LaunchPlaybackGate.hasAttempted()
                var launchAttempted by remember { mutableStateOf(false) }
                val appContext = applicationContext
                LaunchedEffect(playbackController) {
                    viewModel.seedCuratedStationsIfNeeded(appContext)
                    val stations = viewModel.loadLibrary()
                    if (!launchOnOpen || launchAttempted) return@LaunchedEffect
                    val controller = playbackController ?: return@LaunchedEffect
                    launchAttempted = true
                    LaunchPlaybackGate.markAttempted()
                    val snapshot = controller.playbackSnapshot.value
                    if (
                        !shouldStartLaunchPlayback(
                            isPlaying = snapshot.isPlaying,
                            isBuffering = snapshot.isBuffering,
                            isRetryPending = snapshot.isRetryPending,
                        )
                    ) {
                        return@LaunchedEffect
                    }
                    val station =
                        resolveLaunchStation(
                            preference = SettingsStore(appContext).launchPlaybackPreference(),
                            stations = stations,
                            lastStreamUrl = PlaybackStateStore(appContext).lastPlayed()?.streamUrl,
                        ) ?: return@LaunchedEffect
                    if (appContext.suppressesLaunchPlayback()) return@LaunchedEffect
                    playOnLaunch(station, viewModel)
                }

                MainScreen(
                    viewModel = viewModel,
                    onAddStationClick = {
                        addStationLauncher.launch(Intent(this, AddStationActivity::class.java))
                    },
                    onResume = {
                        viewModel.loadStations()
                    },
                    onPlayStation = { station ->
                        coroutineScope.launch { playStation(station, viewModel, playbackController) }
                    },
                    onNowPlayingClick = { station ->
                        val intent =
                            Intent(this, PlaybackActivity::class.java).apply {
                                putExtra(PlaybackActivity.EXTRA_STATION_ID, station.id)
                                putExtra(PlaybackActivity.EXTRA_STATION_NAME, station.name)
                                putExtra(PlaybackActivity.EXTRA_STREAM_URL, station.streamUrl)
                            }
                        // Slides PlaybackActivity up from the bottom over this one (which stays
                        // put via stay.xml) instead of the platform's default cross-fade, so
                        // opening the full player reads as the mini player "expanding" into it.
                        val options =
                            androidx.core.app.ActivityOptionsCompat.makeCustomAnimation(
                                this,
                                R.anim.slide_up_in,
                                R.anim.stay,
                            )
                        startActivity(intent, options.toBundle())
                    },
                    playbackController = playbackController,
                    stationListActions =
                        StationListActions(
                            onDiscoverStationsClick = {
                                discoverStationsLauncher.launch(Intent(this, DiscoverStationsActivity::class.java))
                            },
                            onAlarmClick = {
                                startActivity(Intent(this, AlarmActivity::class.java))
                            },
                            onSettingsClick = {
                                startActivity(Intent(this, SettingsActivity::class.java))
                            },
                            onStationEdit = { station ->
                                val intent =
                                    Intent(this, AddStationActivity::class.java).apply {
                                        putExtra(AddStationActivity.EXTRA_STATION_ID, station.id)
                                    }
                                addStationLauncher.launch(intent)
                            },
                            onStationDelete = { station ->
                                if (viewModel.getCurrentPlayingStationId() == station.id) {
                                    playbackController?.stopPlayback()
                                    viewModel.updateCurrentPlayingStation(null)
                                }
                                viewModel.deleteStation(station)
                            },
                            onStopPlayback = {
                                playbackController?.stopPlayback()
                            },
                        ),
                )
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestNotificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onResume() {
        super.onResume()
        // Reload stations when returning from AddStationActivity
        viewModelRef?.loadStations()
    }

    /** App-launch playback. Not a row tap: no directory click, and it does not toggle a stream off. */
    private fun playOnLaunch(
        station: RadioStation,
        viewModel: MainViewModel,
    ) {
        if (!isNetworkAvailable(this)) {
            android.widget.Toast
                .makeText(this, getString(R.string.error_network), android.widget.Toast.LENGTH_SHORT)
                .show()
            return
        }
        viewModel.updateCurrentPlayingStation(station.id)
        PlaybackCommands.start(this, station, countClick = false)
    }

    // Not yet bound (controller == null) only ever happens for a play tap that lands before
    // rememberPlaybackController()'s ON_START bind completes - send the start command directly,
    // same fallback shape as PlaybackActivity.togglePlayback.
    private suspend fun playStation(
        station: RadioStation,
        viewModel: MainViewModel,
        controller: PlaybackController?,
    ) {
        if (controller == null) {
            if (!isNetworkAvailable(this)) {
                android.widget.Toast
                    .makeText(this, getString(R.string.error_network), android.widget.Toast.LENGTH_SHORT)
                    .show()
                return
            }
            viewModel.updateCurrentPlayingStation(station.id)
            PlaybackCommands.start(this, station)
            return
        }

        when (controller.toggle(station)) {
            ToggleResult.STARTED -> {
                viewModel.updateCurrentPlayingStation(station.id)
            }

            ToggleResult.STOPPED -> {}

            ToggleResult.NETWORK_UNAVAILABLE -> {
                android.widget.Toast
                    .makeText(this, getString(R.string.error_network), android.widget.Toast.LENGTH_SHORT)
                    .show()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: MainViewModel,
    onAddStationClick: () -> Unit,
    onPlayStation: (RadioStation) -> Unit,
    onNowPlayingClick: (RadioStation) -> Unit,
    playbackController: PlaybackController?,
    onResume: () -> Unit,
    stationListActions: StationListActions,
) {
    val stations by viewModel.filteredStations.collectAsState(initial = emptyList())
    val allStations by viewModel.stations.collectAsState(initial = emptyList())
    val searchQuery by viewModel.searchQuery.collectAsState()
    val currentPlayingStationId by viewModel.currentPlayingStationId.collectAsState()
    val swipeHintStationId by viewModel.swipeHintStationId.collectAsState()
    val showMiniPlayer by viewModel.showMiniPlayer.collectAsState()

    // Keeps the long-press App Shortcuts (last played / favorite station) in sync. Re-runs on
    // every loadStations() (including plain onResume), which also happens to be the moment the
    // last-played shortcut picks up any playback started elsewhere in the meantime.
    val shortcutsContext = LocalContext.current
    LaunchedEffect(allStations) {
        AppShortcuts.refresh(shortcutsContext, allStations)
    }

    // Find current playing station by ID
    val currentPlayingStation =
        remember(currentPlayingStationId, allStations) {
            currentPlayingStationId?.let { id ->
                allStations.find { it.id == id }
            }
        }

    val presentation = rememberPlaybackPresentation(playbackController, currentPlayingStation?.streamUrl)
    val isPlaying = presentation.isPlaying
    val hasTimeshift = presentation.hasTimeshift
    val isAtLive = presentation.isAtLive
    val offsetFromLiveMs = presentation.offsetFromLiveMs

    ConnectionErrorToastEffect(presentation.connectionErrorAt)

    val playbackStatus = presentation.status
    // The one value threaded into StationListPane and read for the mini player below - replaces
    // 5 separately-unpacked primitives that used to travel down as individual params and get
    // re-derived per item; see StationListPlaybackState's own doc comment.
    val stationListPlaybackState =
        StationListPlaybackState(
            currentPlayingStationId = currentPlayingStationId,
            isPlaying = isPlaying,
            isStarting = playbackStatus == PlaybackStatus.STARTING,
            isStartError = playbackStatus == PlaybackStatus.ERROR,
            trackTitle = presentation.trackTitle,
        )

    // Reload stations when screen is resumed
    LaunchedEffect(Unit) {
        onResume()
    }

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val snackbarHostState = remember { SnackbarHostState() }
    val stationDeletedMessage = stringResource(R.string.station_deleted)
    val undoLabel = stringResource(R.string.undo)
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is MainScreenEvent.StationDeleted -> {
                    val result =
                        snackbarHostState.showSnackbar(
                            message = stationDeletedMessage,
                            actionLabel = undoLabel,
                            duration = SnackbarDuration.Short,
                        )
                    if (result == SnackbarResult.ActionPerformed) {
                        viewModel.undoDelete(event.station)
                    }
                }
            }
        }
    }

    val shareStationTitle = stringResource(R.string.share_station)
    val onStationShareClick: (RadioStation) -> Unit = { station ->
        coroutineScope.launch {
            try {
                val json = StationBackupJson.toJsonArray(listOf(station))
                StationShare.share(context, json, shareStationTitle, station.name)
            } catch (e: Exception) {
                Toast.makeText(context, context.getString(R.string.export_error), Toast.LENGTH_SHORT).show()
            }
        }
    }

    val settingsStore = remember { SettingsStore(context) }
    var pendingMeteredStation by remember { mutableStateOf<RadioStation?>(null) }
    val onStationItemPlayClick: (RadioStation) -> Unit = { station ->
        if (settingsStore.warnOnMeteredConnection && isMeteredConnection(context)) {
            pendingMeteredStation = station
        } else {
            onPlayStation(station)
        }
    }

    // Sync current playing station from service (single source of truth: ViewModel). Keyed on the
    // live rawPlaybackState (not (playbackController, allStations)) so it re-runs on every snapshot
    // tick instead of only when the controller instance or station list identity changes.
    val rawPlaybackState = rememberRawPlaybackState(playbackController)
    LaunchedEffect(rawPlaybackState, allStations) {
        val currentMediaId = rawPlaybackState.currentMediaId
        if (currentMediaId != null && rawPlaybackState.isPlaying) {
            val foundStation = allStations.find { it.streamUrl == currentMediaId }
            if (foundStation != null && currentPlayingStationId != foundStation.id) {
                viewModel.updateCurrentPlayingStation(foundStation.id)
            }
        }
    }

    Box(
        modifier = Modifier.fillMaxSize().freqcastGradientBackground(),
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            floatingActionButton = {
                FloatingActionButton(
                    onClick = onAddStationClick,
                    containerColor = MaterialTheme.colorScheme.primary,
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = stringResource(R.string.add_station),
                    )
                }
            },
            bottomBar = {
                // On a wide screen the detail pane already shows the full now-playing view
                // persistently, so the mini player would be a redundant second now-playing
                // affordance.
                AnimatedVisibility(visible = currentPlayingStation != null && !isWideScreen() && showMiniPlayer) {
                    currentPlayingStation?.let { station ->
                        val itemStatus = stationListPlaybackState.statusFor(station.id)
                        NowPlayingBottomBar(
                            station = station,
                            stations = stations,
                            playbackStatus = playbackStatus,
                            hasTimeshift = hasTimeshift,
                            isAtLive = isAtLive,
                            trackTitle = itemStatus.trackTitle,
                            offsetFromLiveMs = offsetFromLiveMs,
                            onPlayPauseClick = {
                                if (itemStatus.isPlaying) {
                                    stationListActions.onStopPlayback()
                                } else {
                                    onPlayStation(
                                        station,
                                    )
                                }
                            },
                            onCardClick = { onNowPlayingClick(station) },
                            onSwitchStation = onPlayStation,
                            onRewind5s = {
                                playbackController?.seekBackward(
                                    RadioPlaybackService.TIMESHIFT_SEEK_BACK_MS,
                                )
                            },
                            onReturnToLive = { playbackController?.seekToLive() },
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .windowInsetsPadding(WindowInsets.navigationBars)
                                    .padding(start = Spacing.md, end = Spacing.md, bottom = Spacing.lg),
                        )
                    }
                }
            },
        ) { paddingValues ->
            val listActions =
                stationListActions.copy(
                    onStationShareClick = onStationShareClick,
                    onStationItemPlayClick = onStationItemPlayClick,
                )
            val listPane: @Composable (Modifier) -> Unit = { paneModifier ->
                StationListPane(
                    viewModel = viewModel,
                    stations = stations,
                    searchQuery = searchQuery,
                    playbackState = stationListPlaybackState,
                    currentPlayingStation = currentPlayingStation,
                    onOpenPlayerClick =
                        if (!showMiniPlayer && !isWideScreen()) {
                            onNowPlayingClick
                        } else {
                            null
                        },
                    swipeHintStationId = swipeHintStationId,
                    onSwipeHintConsumed = { viewModel.clearSwipeHint() },
                    actions = listActions,
                    modifier = paneModifier,
                )
            }

            if (isWideScreen()) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets.statusBars)
                            .padding(paddingValues),
                ) {
                    listPane(Modifier.width(360.dp).fillMaxHeight())
                    Box(
                        modifier =
                            Modifier
                                .fillMaxHeight()
                                .width(1.dp)
                                .background(card_border),
                    )
                    Box(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (currentPlayingStation != null) {
                            val skipFromPlayer: (Boolean) -> Unit = skip@{ forward ->
                                val controller = playbackController
                                if (controller == null) {
                                    val target =
                                        if (forward) {
                                            StationNavigator.next(allStations, currentPlayingStation.streamUrl)
                                        } else {
                                            StationNavigator.previous(allStations, currentPlayingStation.streamUrl)
                                        }
                                    if (target != null && target.streamUrl != currentPlayingStation.streamUrl) {
                                        onPlayStation(target)
                                    }
                                    return@skip
                                }
                                val result =
                                    if (forward) {
                                        controller.skipToNext(currentPlayingStation.streamUrl)
                                    } else {
                                        controller.skipToPrevious(currentPlayingStation.streamUrl)
                                    }
                                if (result == ToggleResult.NETWORK_UNAVAILABLE) {
                                    Toast
                                        .makeText(
                                            context,
                                            context.getString(R.string.error_network),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                }
                            }
                            NowPlayingContent(
                                stationName = currentPlayingStation.name,
                                streamUrl = currentPlayingStation.streamUrl,
                                customIcon = currentPlayingStation.customIcon,
                                playbackController = playbackController,
                                presentation = presentation,
                                onPlayStopClick = {
                                    if (isPlaying) {
                                        stationListActions.onStopPlayback()
                                    } else {
                                        onPlayStation(
                                            currentPlayingStation,
                                        )
                                    }
                                },
                                showStationSkip = allStations.size >= 2,
                                onSkipPreviousClick = { skipFromPlayer(false) },
                                onSkipNextClick = { skipFromPlayer(true) },
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            EmptyStationsMessage(
                                icon = "🎧",
                                title = null,
                                message = stringResource(R.string.no_station_selected),
                            )
                        }
                    }
                }
            } else {
                listPane(
                    Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(paddingValues),
                )
            }
        }

        pendingMeteredStation?.let { station ->
            AlertDialog(
                onDismissRequest = { pendingMeteredStation = null },
                containerColor = card_surface,
                titleContentColor = text_primary,
                textContentColor = text_primary,
                title = { Text(stringResource(R.string.metered_connection_dialog_title)) },
                text = { Text(stringResource(R.string.metered_connection_dialog_message)) },
                confirmButton = {
                    TextButton(onClick = {
                        pendingMeteredStation = null
                        onPlayStation(station)
                    }) {
                        Text(stringResource(R.string.metered_connection_continue))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingMeteredStation = null }) {
                        Text(stringResource(R.string.cancel))
                    }
                },
            )
        }
    }
}

/**
 * The station-list actions [MainScreen]/[StationListPane] fire in response to a tap - everything
 * [StationListPane] used to take as 8 separate callback parameters, nearly as much to read as its
 * own body. [onStationShareClick]/[onStationItemPlayClick] can't come from [MainActivity] (they
 * close over Compose state - `coroutineScope`, `settingsStore` - only [MainScreen]'s body has), so
 * defaults let [MainActivity] build a partial instance and [MainScreen] `.copy()` those two in
 * before handing it down.
 */
data class StationListActions(
    val onDiscoverStationsClick: () -> Unit = {},
    val onAlarmClick: () -> Unit = {},
    val onSettingsClick: () -> Unit = {},
    val onStationEdit: (RadioStation) -> Unit = {},
    val onStationDelete: (RadioStation) -> Unit = {},
    val onStationShareClick: (RadioStation) -> Unit = {},
    val onStationItemPlayClick: (RadioStation) -> Unit = {},
    val onStopPlayback: () -> Unit = {},
)

/**
 * Which station is "current" and what state it's in - [MainScreen] derives this once from
 * [com.freqcast.ui.components.PlaybackPresentation] + `currentPlayingStationId` and threads it
 * whole into [StationListPane], replacing 5 separately-unpacked primitives
 * (`currentPlayingStationId`, `isPlaying`, `isStarting`, `startError`, `trackTitle`) that used to
 * travel down as individual params. [statusFor] is the single place "is this station playing"
 * gets answered - both the per-item [StationItem] row and the mini player ([NowPlayingBottomBar])
 * call it instead of each re-deriving their own `isStationPlaying`-shaped local.
 */
data class StationListPlaybackState(
    val currentPlayingStationId: Long?,
    val isPlaying: Boolean,
    val isStarting: Boolean,
    val isStartError: Boolean,
    val trackTitle: String?,
) {
    fun statusFor(stationId: Long): StationPlaybackItemStatus {
        val isActive = currentPlayingStationId == stationId
        val isItemPlaying = isActive && isPlaying
        return StationPlaybackItemStatus(
            isActive = isActive,
            isPlaying = isItemPlaying,
            isStarting = isActive && isStarting,
            isStartError = isActive && isStartError,
            trackTitle = if (isItemPlaying) trackTitle else null,
        )
    }
}

/** One station's playback state, as answered by [StationListPlaybackState.statusFor]. */
data class StationPlaybackItemStatus(
    val isActive: Boolean,
    val isPlaying: Boolean,
    val isStarting: Boolean,
    val isStartError: Boolean,
    val trackTitle: String?,
)

// The station list + its header row (Discover chip, overflow menu) and search field. Shared by
// MainScreen's phone layout (fills the whole screen) and its wide-screen two-pane layout (the
// left pane, alongside a persistent NowPlayingContent detail pane on the right).
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StationListPane(
    viewModel: MainViewModel,
    stations: List<RadioStation>,
    searchQuery: String,
    playbackState: StationListPlaybackState,
    currentPlayingStation: RadioStation?,
    onOpenPlayerClick: ((RadioStation) -> Unit)?,
    swipeHintStationId: Long?,
    onSwipeHintConsumed: () -> Unit,
    actions: StationListActions,
    modifier: Modifier = Modifier,
) {
    val stationGrid by viewModel.stationGrid.collectAsState()
    val animateStationLayout by viewModel.animateStationLayout.collectAsState()
    var showMenu by remember { mutableStateOf(false) }
    val toggleStation: (RadioStation) -> Unit = { station ->
        if (playbackState.statusFor(station.id).isPlaying) {
            actions.onStopPlayback()
        } else {
            actions.onStationItemPlayClick(station)
        }
    }

    Column(modifier = modifier) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.md, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AssistChip(
                onClick = actions.onDiscoverStationsClick,
                label = { Text(stringResource(R.string.discover_stations)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.TravelExplore,
                        contentDescription = null,
                        tint = glass_accent,
                    )
                },
                shape = MaterialTheme.shapes.medium,
                colors =
                    AssistChipDefaults.assistChipColors(
                        containerColor = card_surface,
                        labelColor = text_primary,
                    ),
                border = AssistChipDefaults.assistChipBorder(enabled = true, borderColor = card_border),
            )
            Spacer(modifier = Modifier.weight(1f))
            StationViewToggle(
                grid = stationGrid,
                onGridChange = viewModel::setStationGrid,
            )
            Box {
                IconButton(onClick = { showMenu = true }) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = stringResource(R.string.more_options),
                        tint = text_secondary,
                    )
                }
                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                    if (currentPlayingStation != null && onOpenPlayerClick != null) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.open_player)) },
                            onClick = {
                                showMenu = false
                                onOpenPlayerClick(currentPlayingStation)
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.alarms)) },
                        onClick = {
                            showMenu = false
                            actions.onAlarmClick()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.settings)) },
                        onClick = {
                            showMenu = false
                            actions.onSettingsClick()
                        },
                    )
                }
            }
        }

        AnimatedVisibility(visible = viewModel.stations.value.size > 4) {
            TextField(
                value = searchQuery,
                onValueChange = { viewModel.updateSearchQuery(it) },
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.md, vertical = Spacing.sm),
                placeholder = { Text(stringResource(R.string.search_stations)) },
                colors =
                    TextFieldDefaults.colors(
                        focusedContainerColor = card_surface,
                        unfocusedContainerColor = card_surface,
                        focusedTextColor = text_secondary,
                        unfocusedTextColor = text_secondary,
                    ),
                shape = MaterialTheme.shapes.medium,
            )
        }

        if (stations.isEmpty() && searchQuery.isBlank()) {
            EmptyStationsMessage(
                icon = "📻",
                title = stringResource(R.string.app_name),
                message = stringResource(R.string.no_stations),
            )
        } else if (stations.isEmpty() && searchQuery.isNotBlank()) {
            val catalogFallback by viewModel.catalogFallback.collectAsState()
            val fallbackContext = LocalContext.current
            CatalogFallbackSection(
                localEmptyMessage = stringResource(R.string.no_search_results),
                fallback = catalogFallback,
                onAddClick = { station -> viewModel.addStationFromCatalog(fallbackContext, station) },
            )
        } else {
            StationBrowser(
                stations = stations,
                searchQuery = searchQuery,
                playbackState = playbackState,
                onOpenPlayerClick = onOpenPlayerClick,
                swipeHintStationId = swipeHintStationId,
                onSwipeHintConsumed = onSwipeHintConsumed,
                actions = actions,
                stationGrid = stationGrid,
                animateLayout = animateStationLayout,
                onToggle = toggleStation,
                onMove = { from, to -> viewModel.moveStation(from, to) },
                onDragStopped = { viewModel.persistStationOrder() },
            )
        }
    }
}

/**
 * Shown in place of [EmptyStationsMessage] once the local search comes up empty for a non-trivial
 * query — see [MainViewModel.catalogFallback]. [fallback] stays empty (no separate error text)
 * both while the debounced search hasn't produced results yet and if it fails outright, so this
 * quietly degrades back to the same message [EmptyStationsMessage] would show on its own.
 */
@Composable
private fun CatalogFallbackSection(
    localEmptyMessage: String,
    fallback: CatalogFallbackState,
    onAddClick: (RadioBrowserStation) -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.md, vertical = Spacing.sm),
    ) {
        Text(
            text = localEmptyMessage,
            style = MaterialTheme.typography.bodyMedium,
            color = text_secondary,
        )

        if (fallback.results.isNotEmpty()) {
            Text(
                text = stringResource(R.string.search_catalog_results_label),
                style = MaterialTheme.typography.labelSmall,
                color = text_secondary,
                modifier = Modifier.padding(top = Spacing.md, bottom = Spacing.sm),
            )
            fallback.results.forEach { station ->
                RadioBrowserResultCard(
                    station = station,
                    isAdded = fallback.addedUrls.contains(station.url),
                    onAddClick = { onAddClick(station) },
                )
                Spacer(modifier = Modifier.height(Spacing.sm))
            }
        }
    }
}

@Composable
private fun EmptyStationsMessage(
    icon: String,
    title: String?,
    message: String,
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Weighted spacers (rather than Box centering) keep this truly centered
        // regardless of the bottom inset Scaffold reserves for the FAB.
        Spacer(modifier = Modifier.weight(1f))
        Box(
            modifier =
                Modifier
                    .size(96.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(card_surface_active),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = icon,
                style = MaterialTheme.typography.displayMedium,
            )
        }
        Spacer(modifier = Modifier.height(20.dp))
        if (title != null) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = text_secondary,
            )
            Spacer(modifier = Modifier.height(Spacing.sm))
        }
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = text_secondary,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.weight(1f))
    }
}

private fun isMeteredConnection(context: Context): Boolean {
    val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    return connectivityManager.isActiveNetworkMetered
}
