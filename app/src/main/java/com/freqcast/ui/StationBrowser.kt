package com.freqcast.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.freqcast.R
import com.freqcast.data.RadioStation
import com.freqcast.ui.components.StationGridItem
import com.freqcast.ui.components.StationItem
import com.freqcast.ui.components.dragContainer
import com.freqcast.ui.components.rememberDragDropState
import com.freqcast.ui.theme.Spacing
import com.freqcast.ui.theme.card_border
import com.freqcast.ui.theme.card_surface
import com.freqcast.ui.theme.glass_accent
import com.freqcast.ui.theme.text_hint

/**
 * List or grid of saved stations (ADR-0065). The header toggle lives in [StationViewToggle]; this
 * owns the layout swap and the grid's long-press menu. The swap is the shared-bounds morph unless
 * [animateLayout] is off (ADR-0067).
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun StationBrowser(
    stations: List<RadioStation>,
    searchQuery: String,
    playbackState: StationListPlaybackState,
    onOpenPlayerClick: ((RadioStation) -> Unit)?,
    swipeHintStationId: Long?,
    onSwipeHintConsumed: () -> Unit,
    actions: StationListActions,
    stationGrid: Boolean,
    animateLayout: Boolean,
    onToggle: (RadioStation) -> Unit,
    onMove: (Int, Int) -> Unit,
    onDragStopped: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // The grid's long-press menu. Cleared on a view change so a popup anchored to a row that is
    // leaving the composition cannot outlive that row.
    var actionStationId by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(stationGrid) { actionStationId = null }

    if (animateLayout) {
        SharedTransitionLayout(modifier = modifier.fillMaxSize()) {
            val sharedTransitionScope = this
            AnimatedContent(
                targetState = stationGrid,
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(180)) },
                label = "stationLayout",
                modifier = Modifier.fillMaxSize(),
            ) { grid ->
                StationLayouts(
                    grid = grid,
                    stations = stations,
                    searchQuery = searchQuery,
                    playbackState = playbackState,
                    onOpenPlayerClick = onOpenPlayerClick,
                    swipeHintStationId = swipeHintStationId,
                    onSwipeHintConsumed = onSwipeHintConsumed,
                    actions = actions,
                    actionStationId = actionStationId,
                    onActionStationId = { actionStationId = it },
                    onToggle = onToggle,
                    onMove = onMove,
                    onDragStopped = onDragStopped,
                    sharedModifier = { stationId ->
                        with(sharedTransitionScope) {
                            stationSharedBounds(stationId, this@AnimatedContent)
                        }
                    },
                )
            }
        }
    } else {
        StationLayouts(
            grid = stationGrid,
            stations = stations,
            searchQuery = searchQuery,
            playbackState = playbackState,
            onOpenPlayerClick = onOpenPlayerClick,
            swipeHintStationId = swipeHintStationId,
            onSwipeHintConsumed = onSwipeHintConsumed,
            actions = actions,
            actionStationId = actionStationId,
            onActionStationId = { actionStationId = it },
            onToggle = onToggle,
            onMove = onMove,
            onDragStopped = onDragStopped,
            sharedModifier = { Modifier },
            modifier = modifier,
        )
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun SharedTransitionScope.stationSharedBounds(
    stationId: Long,
    animatedVisibilityScope: AnimatedVisibilityScope,
): Modifier =
    Modifier.sharedBounds(
        sharedContentState = rememberSharedContentState(key = stationId),
        animatedVisibilityScope = animatedVisibilityScope,
        boundsTransform = BoundsTransform { _, _ -> tween(durationMillis = 520) },
    )

@Composable
private fun StationLayouts(
    grid: Boolean,
    stations: List<RadioStation>,
    searchQuery: String,
    playbackState: StationListPlaybackState,
    onOpenPlayerClick: ((RadioStation) -> Unit)?,
    swipeHintStationId: Long?,
    onSwipeHintConsumed: () -> Unit,
    actions: StationListActions,
    actionStationId: Long?,
    onActionStationId: (Long?) -> Unit,
    onToggle: (RadioStation) -> Unit,
    onMove: (Int, Int) -> Unit,
    onDragStopped: () -> Unit,
    sharedModifier: @Composable (Long) -> Modifier,
    modifier: Modifier = Modifier,
) {
    if (grid) {
        StationGrid(
            stations = stations,
            playbackState = playbackState,
            onOpenPlayerClick = onOpenPlayerClick,
            actionStationId = actionStationId,
            onActionStationId = onActionStationId,
            onToggle = onToggle,
            actions = actions,
            sharedModifier = sharedModifier,
            modifier = modifier,
        )
    } else {
        StationLazyList(
            stations = stations,
            searchQuery = searchQuery,
            playbackState = playbackState,
            onOpenPlayerClick = onOpenPlayerClick,
            swipeHintStationId = swipeHintStationId,
            onSwipeHintConsumed = onSwipeHintConsumed,
            onToggle = onToggle,
            actions = actions,
            onMove = onMove,
            onDragStopped = onDragStopped,
            sharedModifier = sharedModifier,
            modifier = modifier,
        )
    }
}

private val stationListPadding =
    PaddingValues(
        start = Spacing.md,
        end = Spacing.md,
        top = Spacing.sm,
        bottom = 88.dp,
    )

@Composable
private fun StationLazyList(
    stations: List<RadioStation>,
    searchQuery: String,
    playbackState: StationListPlaybackState,
    onOpenPlayerClick: ((RadioStation) -> Unit)?,
    swipeHintStationId: Long?,
    onSwipeHintConsumed: () -> Unit,
    onToggle: (RadioStation) -> Unit,
    actions: StationListActions,
    onMove: (Int, Int) -> Unit,
    onDragStopped: () -> Unit,
    sharedModifier: @Composable (Long) -> Modifier,
    modifier: Modifier = Modifier,
) {
    val lazyListState = rememberLazyListState()
    val dragDropState =
        rememberDragDropState(
            lazyListState = lazyListState,
            onDragStopped = onDragStopped,
            onMove = onMove,
        )
    // Drag only against the full list. A search hides rows, so moving one past them would
    // not say where it lands. The grid has no drag either (ADR-0065): long-press is its menu.
    LazyColumn(
        state = lazyListState,
        modifier =
            modifier
                .fillMaxSize()
                .then(if (searchQuery.isBlank()) Modifier.dragContainer(dragDropState) else Modifier),
        contentPadding = stationListPadding,
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        itemsIndexed(
            items = stations,
            key = { _, station -> station.id },
        ) { _, station ->
            val itemStatus = playbackState.statusFor(station.id)
            val isDragging = station.id == dragDropState.draggingItemKey
            StationItem(
                station = station,
                isActive = itemStatus.isActive,
                isPlaying = itemStatus.isPlaying,
                isStarting = itemStatus.isStarting,
                isStartError = itemStatus.isStartError,
                isDragging = isDragging,
                trackTitle = itemStatus.trackTitle,
                playSwipeHint = station.id == swipeHintStationId,
                onSwipeHintConsumed = onSwipeHintConsumed,
                onPlayClick = { onToggle(station) },
                onEditClick = { actions.onStationEdit(station) },
                onDeleteClick = { actions.onStationDelete(station) },
                onShareClick = { actions.onStationShareClick(station) },
                onOpenPlayerClick =
                    onOpenPlayerClick
                        ?.takeIf { itemStatus.isActive }
                        ?.let { callback -> { callback(station) } },
                modifier =
                    sharedModifier(station.id)
                        .fillMaxWidth()
                        .widthIn(max = 600.dp)
                        .zIndex(if (isDragging) 1f else 0f)
                        .graphicsLayer {
                            translationY = if (isDragging) dragDropState.draggingItemOffset else 0f
                        },
            )
        }
    }
}

@Composable
private fun StationGrid(
    stations: List<RadioStation>,
    playbackState: StationListPlaybackState,
    onOpenPlayerClick: ((RadioStation) -> Unit)?,
    actionStationId: Long?,
    onActionStationId: (Long?) -> Unit,
    onToggle: (RadioStation) -> Unit,
    actions: StationListActions,
    sharedModifier: @Composable (Long) -> Modifier,
    modifier: Modifier = Modifier,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(108.dp),
        modifier = modifier.fillMaxSize(),
        contentPadding = stationListPadding,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        items(
            items = stations,
            key = { it.id },
        ) { station ->
            val itemStatus = playbackState.statusFor(station.id)
            Box(modifier = sharedModifier(station.id).fillMaxWidth()) {
                StationGridItem(
                    station = station,
                    isActive = itemStatus.isActive,
                    isPlaying = itemStatus.isPlaying,
                    onPlayClick = { onToggle(station) },
                    onLongClick = { onActionStationId(station.id) },
                    onOpenPlayerClick =
                        onOpenPlayerClick
                            ?.takeIf { itemStatus.isActive }
                            ?.let { callback -> { callback(station) } },
                )
                DropdownMenu(
                    expanded = actionStationId == station.id,
                    onDismissRequest = { onActionStationId(null) },
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.share_station)) },
                        onClick = {
                            onActionStationId(null)
                            actions.onStationShareClick(station)
                        },
                    )
                    if (!station.isCurated) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.edit)) },
                            onClick = {
                                onActionStationId(null)
                                actions.onStationEdit(station)
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.delete)) },
                        onClick = {
                            onActionStationId(null)
                            actions.onStationDelete(station)
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun StationViewToggle(
    grid: Boolean,
    onGridChange: (Boolean) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .clip(CircleShape)
                .background(card_surface)
                .border(BorderStroke(1.dp, card_border), CircleShape)
                .padding(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StationViewToggleButton(
            selected = !grid,
            icon = Icons.AutoMirrored.Filled.List,
            label = stringResource(R.string.stations_view_list),
            onSelect = { onGridChange(false) },
        )
        StationViewToggleButton(
            selected = grid,
            icon = Icons.Default.Apps,
            label = stringResource(R.string.stations_view_grid),
            onSelect = { onGridChange(true) },
        )
    }
}

@Composable
private fun StationViewToggleButton(
    selected: Boolean,
    icon: ImageVector,
    label: String,
    onSelect: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(if (selected) glass_accent.copy(alpha = 0.22f) else card_surface)
                .selectable(
                    selected = selected,
                    onClick = onSelect,
                    role = Role.RadioButton,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = ripple(bounded = false, radius = 20.dp),
                ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (selected) glass_accent else text_hint,
        )
    }
}
