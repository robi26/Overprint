package ch.steigis.overprint.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ch.steigis.overprint.domain.model.MapMetric
import ch.steigis.overprint.domain.model.TrackPoint
import ch.steigis.overprint.domain.model.availableMapMetrics
import ch.steigis.overprint.domain.model.shortTitle
import ch.steigis.overprint.ui.components.GradientTrackMap

/**
 * One activity's map, full screen: opened by tapping the map on the overview. It carries the same
 * metric chooser the card has, so the colouring can be changed here too; back closes it again.
 * Pinching works as on the card, and the full screen map additionally takes the Google Maps style
 * "double tap, then hold and drag up or down" zoom (see [GradientTrackMap]).
 */
@Composable
fun ActivityMapScreen(
    title: String,
    track: List<TrackPoint>,
    metric: MapMetric,
    onMetric: (MapMetric) -> Unit,
    onBack: () -> Unit,
) {
    val metrics = remember(track) { track.availableMapMetrics() }
    val hasTrack = remember(track) { track.any { it.latitude != null && it.longitude != null } }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (hasTrack) {
            GradientTrackMap(
                track = track,
                metric = metric,
                modifier = Modifier.fillMaxSize(),
                doubleTapDragZoom = true,
            )
        } else {
            Text(
                "No GPS track for this activity.",
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // The map's own controls sit at the top right (layers) and bottom right (zoom), so the
        // overlay keeps clear of them on the right and of the colour legend at the bottom left.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, top = 12.dp, end = 84.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalIconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                }
                if (title.isNotBlank()) {
                    Text(
                        title,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.82f))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (metrics.isNotEmpty()) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    metrics.forEach { m ->
                        FilterChip(
                            selected = metric == m,
                            onClick = { onMetric(m) },
                            label = { Text(m.shortTitle()) },
                        )
                    }
                }
            }
        }
    }
}
