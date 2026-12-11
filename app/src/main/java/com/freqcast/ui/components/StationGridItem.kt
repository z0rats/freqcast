package com.freqcast.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.freqcast.R
import com.freqcast.data.RadioStation
import com.freqcast.ui.theme.Spacing
import com.freqcast.ui.theme.card_border
import com.freqcast.ui.theme.card_surface
import com.freqcast.ui.theme.card_surface_active
import com.freqcast.ui.theme.glass_accent
import com.freqcast.ui.theme.text_primary
import com.freqcast.util.EmojiGenerator
import com.freqcast.util.IconStorage

/**
 * One cell of the station grid (ADR-0065). The whole cell toggles playback, same as a [StationItem]
 * row. A long-press opens share/edit/delete — the row's swipe reveal has no room in a cell.
 */
@Composable
fun StationGridItem(
    station: RadioStation,
    isActive: Boolean,
    isPlaying: Boolean,
    onPlayClick: () -> Unit,
    onLongClick: () -> Unit,
    onOpenPlayerClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val shape = MaterialTheme.shapes.medium
    val actionLabel = stringResource(if (isPlaying) R.string.pause else R.string.play)
    Box(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 112.dp)
                    .clip(shape)
                    .background(if (isActive) card_surface_active else card_surface)
                    .border(
                        border =
                            if (isActive) {
                                BorderStroke(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f))
                            } else {
                                BorderStroke(1.dp, card_border)
                            },
                        shape = shape,
                    ).combinedClickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(),
                        onClickLabel = actionLabel,
                        onLongClickLabel = stringResource(R.string.more_options),
                        onLongClick = onLongClick,
                        onClick = onPlayClick,
                    ).padding(vertical = 10.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(modifier = Modifier.size(52.dp), contentAlignment = Alignment.Center) {
                val iconBitmap = rememberStationIconBitmap(station.customIcon)
                if (iconBitmap != null) {
                    Image(
                        bitmap = iconBitmap.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize().clip(CircleShape),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Text(
                        text =
                            station.customIcon?.takeUnless(IconStorage::isImagePath)
                                ?: EmojiGenerator.getEmojiForStation(station.name, station.streamUrl),
                        style = MaterialTheme.typography.headlineMedium,
                    )
                }
                if (isPlaying) {
                    Box(
                        modifier =
                            Modifier
                                .align(Alignment.BottomEnd)
                                .size(22.dp)
                                .background(glass_accent.copy(alpha = 0.22f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Pause,
                            contentDescription = null,
                            tint = glass_accent,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
            Text(
                text = station.name,
                style = MaterialTheme.typography.labelLarge,
                color = text_primary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = Spacing.xs),
            )
        }
        if (isActive && onOpenPlayerClick != null) {
            IconButton(
                onClick = onOpenPlayerClick,
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .background(card_surface, CircleShape),
            ) {
                Icon(
                    imageVector = Icons.Default.OpenInFull,
                    contentDescription = stringResource(R.string.open_player),
                    tint = glass_accent,
                )
            }
        }
    }
}
