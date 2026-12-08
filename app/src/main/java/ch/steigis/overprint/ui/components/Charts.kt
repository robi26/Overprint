package ch.steigis.overprint.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ch.steigis.overprint.domain.model.ChartMetric
import ch.steigis.overprint.domain.model.MapMetric
import ch.steigis.overprint.domain.model.TrackPoint
import ch.steigis.overprint.domain.model.chartValue
import ch.steigis.overprint.domain.model.formatChartValue
import ch.steigis.overprint.domain.model.mapValue
import ch.steigis.overprint.domain.model.shortTitle
import ch.steigis.overprint.domain.model.unit
import ch.steigis.overprint.domain.stats.HistogramBin
import ch.steigis.overprint.domain.stats.ScatterPoint
import ch.steigis.overprint.domain.stats.TrendPoint
import ch.steigis.overprint.domain.stats.chartSeries
import ch.steigis.overprint.ui.heatmap.BaseMapStyle
import ch.steigis.overprint.ui.heatmap.MapCamera
import ch.steigis.overprint.ui.heatmap.MapLayerMenu
import ch.steigis.overprint.ui.heatmap.MapZoomButtons
import ch.steigis.overprint.ui.heatmap.OsmTileLayer
import ch.steigis.overprint.ui.heatmap.detectDoubleTapDragZoom
import ch.steigis.overprint.ui.heatmap.fitCamera
import ch.steigis.overprint.ui.heatmap.geoToScreen
import ch.steigis.overprint.ui.heatmap.pan
import ch.steigis.overprint.ui.heatmap.zoomBy
import ch.steigis.overprint.ui.theme.toComposeColor
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

fun metricColor(t: Float): Color {
    val clamped = t.coerceIn(0f, 1f)
    val r = if (clamped < 0.5f) clamped * 2f else 1f
    val g = if (clamped < 0.5f) 0.85f else 1f - (clamped - 0.5f) * 1.6f
    val b = if (clamped < 0.5f) 1f - clamped * 1.4f else 0.15f
    return Color(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f))
}

fun TrackPoint.valueOf(metric: ChartMetric): Double? = chartValue(metric)

/**
 * A titled card. When [content] holds a chart, the card shows an expand button and a tap on the
 * chart opens the whole card full screen (see [ChartFullScreen]), where the chart can be zoomed,
 * scrolled and read exactly.
 */
@Composable
fun ChartCard(
    title: String,
    modifier: Modifier = Modifier,
    headline: String? = null,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    var expanded by rememberSaveable { mutableStateOf(false) }
    val host = remember { ChartHost { expanded = true } }
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(colors.surface)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // The header opens the chart too, not just the plot and the icon.
        Column(
            if (host.charts > 0) Modifier.clickable { expanded = true } else Modifier,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title.uppercase(Locale.getDefault()),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant,
                    letterSpacing = 1.1.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (host.charts > 0) {
                    Icon(
                        Icons.Outlined.OpenInFull,
                        contentDescription = "Show $title full screen",
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { expanded = true }
                            .padding(4.dp)
                            .size(18.dp),
                        tint = colors.onSurfaceVariant,
                    )
                }
            }
            if (!headline.isNullOrBlank()) {
                Text(
                    headline,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.onSurface,
                )
            }
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        CompositionLocalProvider(LocalChartHost provides host) { content() }
    }
    if (expanded) {
        ChartFullScreen(title, headline, subtitle, onDismiss = { expanded = false }, content = content)
    }
}

/**
 * The metric-coloured track on a street map. [onExpand] makes it a single tap target that opens the
 * same map full screen (see ActivityMapScreen); panning and pinching work either way.
 * [doubleTapDragZoom] adds the "double tap, then hold and drag up or down" zoom known from Google
 * Maps; it belongs on the full screen map, where a tap does not mean anything else.
 */
@Composable
fun GradientTrackMap(
    track: List<TrackPoint>,
    metric: MapMetric,
    modifier: Modifier = Modifier.height(240.dp),
    onExpand: (() -> Unit)? = null,
    doubleTapDragZoom: Boolean = false,
) {
    val pts = remember(track) { track.filter { it.latitude != null && it.longitude != null } }
    val values = pts.map { it.mapValue(metric) }
    val minV = values.filterNotNull().minOrNull() ?: 0.0
    val maxV = values.filterNotNull().maxOrNull() ?: 1.0
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.5f
    var baseStyle by remember { mutableStateOf(BaseMapStyle.STREETS) }
    val trackKey = pts.firstOrNull()?.activityId ?: pts.size
    var camera by remember(trackKey) {
        val lats = pts.mapNotNull { it.latitude }
        val lons = pts.mapNotNull { it.longitude }
        mutableStateOf(
            MapCamera(
                lats.takeIf { it.isNotEmpty() }?.average() ?: 47.3769,
                lons.takeIf { it.isNotEmpty() }?.average() ?: 8.5417,
                15.0,
            ),
        )
    }
    var mapSize by remember { mutableStateOf(IntSize.Zero) }
    // On while the double-tap-and-drag zoom runs: panning then stands back for that gesture.
    val dragZoomActive = remember { mutableStateOf(false) }

    LaunchedEffect(trackKey, pts.size, mapSize.width, mapSize.height) {
        if (pts.size < 2 || mapSize.width < 8 || mapSize.height < 8) return@LaunchedEffect
        camera = fitCamera(
            minLat = pts.minOf { it.latitude!! },
            maxLat = pts.maxOf { it.latitude!! },
            minLon = pts.minOf { it.longitude!! },
            maxLon = pts.maxOf { it.longitude!! },
            width = mapSize.width.toFloat(),
            height = mapSize.height.toFloat(),
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceVariant)
            .onSizeChanged { mapSize = it }
            .pointerInput(pts) {
                detectTransformGestures { centroid, panChange, zoom, _ ->
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val h = size.height.toFloat().coerceAtLeast(1f)
                    // Read the camera itself, not a copy from the last recomposition: several pointer
                    // events can arrive in between, and each one only carries its own change.
                    var next = camera.zoomBy(zoom, centroid.x, centroid.y, w, h)
                    // While the double-tap-and-drag zoom runs, that gesture owns the movement.
                    if (!dragZoomActive.value) next = next.pan(panChange.x, panChange.y)
                    camera = next
                }
            }
            .pointerInput(pts, doubleTapDragZoom) {
                if (doubleTapDragZoom) {
                    detectDoubleTapDragZoom(
                        onActive = { dragZoomActive.value = it },
                        onZoom = { factor, focus ->
                            camera = camera.zoomBy(
                                factor,
                                focus.x,
                                focus.y,
                                size.width.toFloat().coerceAtLeast(1f),
                                size.height.toFloat().coerceAtLeast(1f),
                            )
                        },
                    )
                }
            }
            .pointerInput(onExpand) {
                // A tap (a gesture without a drag) opens the map full screen.
                if (onExpand != null) detectTapGestures { onExpand.invoke() }
            }
            .semantics {
                if (onExpand != null) {
                    role = Role.Button
                    contentDescription = "Open the map full screen"
                    onClick(label = "Open the map full screen") {
                        onExpand.invoke()
                        true
                    }
                }
            },
    ) {
        OsmTileLayer(
            camera = camera,
            viewport = mapSize,
            style = baseStyle,
            dimForDarkTheme = dark,
        )
        Canvas(Modifier.fillMaxSize()) {
            if (pts.size < 2) return@Canvas
            fun pt(p: TrackPoint) = camera.geoToScreen(p.latitude!!, p.longitude!!, size.width, size.height)
            for (i in 1 until pts.size) {
                val a = pts[i - 1]
                val b = pts[i]
                val v = b.mapValue(metric) ?: a.mapValue(metric)
                val t = if (v == null || maxV == minV) 0.5f else ((v - minV) / (maxV - minV)).toFloat()
                drawLine(
                    color = metricColor(t),
                    start = pt(a),
                    end = pt(b),
                    strokeWidth = 7f,
                    cap = StrokeCap.Round,
                )
            }
            drawCircle(Color(0xFF5CE6B8), 10f, pt(pts.first()))
            drawCircle(Color(0xFFE24B4B), 10f, pt(pts.last()))
        }
        MapLayerMenu(
            baseStyle = baseStyle,
            onBaseStyle = { baseStyle = it },
            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
        )
        MapZoomButtons(
            zoom = camera.zoom,
            onZoom = { camera = camera.copy(zoom = it) },
            modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
        )
        if (onExpand != null) {
            // The whole map is the tap target; this is only the hint that it can be expanded, so it
            // stays out of the screen reader's way.
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surface.copy(alpha = 0.82f))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .clearAndSetSemantics {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    Icons.Outlined.OpenInFull,
                    contentDescription = null,
                    tint = if (dark) Color.White.copy(alpha = 0.9f) else colors.onSurface,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    "Full screen",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (dark) Color.White.copy(alpha = 0.85f) else colors.onSurface,
                )
            }
        }
        Text(
            "Map colour = ${metric.name.lowercase().replace('_', ' ')}",
            style = MaterialTheme.typography.labelSmall,
            color = if (dark) Color.White.copy(alpha = 0.85f) else colors.onSurface,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 12.dp, bottom = 12.dp, end = 72.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surface.copy(alpha = 0.82f))
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
fun TrackChart(
    track: List<TrackPoint>,
    metrics: Set<ChartMetric>,
    metricUnits: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val ordered = remember(track, metrics, metricUnits) {
        metrics.mapNotNull { m ->
            val series = chartSeries(track) { it.chartValue(m, metricUnits) }.sortedBy { it.first }
            if (series.size < 2) null else m to series
        }
    }
    if (ordered.isEmpty()) {
        ChartEmpty()
        return
    }
    val mode = rememberChartMode()
    val viewport = rememberChartViewport(track.firstOrNull()?.activityId ?: track.size)
    val fullMin = remember(ordered) { ordered.minOf { it.second.first().first } }
    val fullMax = remember(ordered) { ordered.maxOf { it.second.last().first } }
    val fullSpan = (fullMax - fullMin).coerceAtLeast(1e-3)
    val x0 = fullMin + fullSpan * viewport.start
    val x1 = fullMin + fullSpan * viewport.end
    val visible = remember(ordered, x0, x1) {
        ordered.map { (metric, series) -> metric to seriesBetween(series, x0, x1) }
            .filter { it.second.size >= 2 }
    }
    if (visible.isEmpty()) {
        ChartEmpty()
        return
    }
    fun fractionOf(x: Double): Double = (x - fullMin) / fullSpan
    val selectedX = viewport.selection?.let { fullMin + it.x * fullSpan }
    val primary = visible.first()
    val secondary = visible.getOrNull(1)
    val colors = MaterialTheme.colorScheme
    val grid = colors.outline.copy(alpha = 0.45f)
    val cursor = colors.onSurface
    val primaryTicks = niceAxisTicks(primary.second, primary.first)
    val primaryRange = primaryTicks.first() to primaryTicks.last()
    val secondaryTicks = secondary?.let { niceAxisTicks(it.second, it.first) }.orEmpty()
    val secondaryRange = secondaryTicks.takeIf { it.size >= 2 }?.let { it.first() to it.last() }
    val readout = selectedX?.let { x ->
        ChartReadout(
            clockLabel(x),
            visible.mapNotNull { (metric, series) ->
                nearest(series, x)?.let { (_, value) ->
                    ReadoutEntry(
                        chartLineColor(metric),
                        "${metric.shortTitle()} ${formatChartValue(metric, value)} ${metric.unit(metricUnits)}",
                    )
                }
            },
        )
    }

    ChartFrame(mode, viewport, readout, cardHeight = 200.dp, modifier = modifier) { plot ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            AxisUnit(primary.first.unit(metricUnits), chartLineColor(primary.first))
            if (secondary != null) {
                AxisUnit(secondary.first.unit(metricUnits), chartLineColor(secondary.first))
            }
        }
        Row(plot.fillMaxWidth()) {
            AxisLabels(
                primaryTicks.reversed().map { formatChartTick(primary.first, it) },
                color = chartLineColor(primary.first),
            )
            Canvas(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clipToBounds()
                    .chartGestures(viewport, mode, zoomInCard = true),
            ) {
                primaryTicks.forEach { v ->
                    val y = yPos(v, primaryRange.first, primaryRange.second, size.height)
                    drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                }
                visible.forEachIndexed { index, (metric, series) ->
                    val range = if (index == 0) primaryRange
                    else if (index == 1 && secondaryRange != null) secondaryRange
                    else valueRange(series)
                    val line = chartLineColor(metric)
                    val path = Path()
                    val fill = Path()
                    var lastPx = 0f
                    series.forEachIndexed { i, (x, y) ->
                        val px = viewport.xOf(fractionOf(x), size.width)
                        val py = yPos(y, range.first, range.second, size.height)
                        if (i == 0) {
                            path.moveTo(px, py)
                            fill.moveTo(px, size.height)
                            fill.lineTo(px, py)
                        } else {
                            path.lineTo(px, py)
                            fill.lineTo(px, py)
                        }
                        lastPx = px
                    }
                    if (index == 0) {
                        fill.lineTo(lastPx, size.height)
                        fill.close()
                        drawPath(fill, Brush.verticalGradient(listOf(line.copy(alpha = 0.22f), Color.Transparent)))
                    }
                    drawPath(path, line, style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round))
                }
                selectedX?.let { x ->
                    val px = viewport.xOf(fractionOf(x), size.width)
                    drawLine(cursor.copy(alpha = 0.35f), Offset(px, 0f), Offset(px, size.height), 1.5.dp.toPx())
                    visible.forEachIndexed { index, (metric, series) ->
                        val pt = nearest(series, x) ?: return@forEachIndexed
                        val range = if (index == 0) primaryRange
                        else if (index == 1 && secondaryRange != null) secondaryRange
                        else valueRange(series)
                        val py = yPos(pt.second, range.first, range.second, size.height)
                        val ptx = viewport.xOf(fractionOf(pt.first), size.width)
                        drawCircle(cursor, 5.dp.toPx(), Offset(ptx, py))
                        drawCircle(chartLineColor(metric), 3.dp.toPx(), Offset(ptx, py))
                    }
                }
            }
            if (secondary != null && secondaryRange != null) {
                AxisLabels(
                    secondaryTicks.reversed().map { formatChartTick(secondary.first, it) },
                    color = chartLineColor(secondary.first),
                    alignEnd = false,
                )
            }
        }
        if (mode.fullScreen) {
            PositionedXLabels((0..4).map { i -> (i / 4f) to clockLabel(x0 + (x1 - x0) * i / 4.0) }, start = 46.dp)
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 46.dp, top = 8.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            visible.forEach { (metric, _) ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(chartLineColor(metric)))
                    Text(
                        "${metric.shortTitle()} ${metric.unit(metricUnits)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
        if (!mode.fullScreen) CardChartHint(mode, zoomable = true)
    }
}

/** The points of [series] (sorted by x) between [x0] and [x1], plus one on each side so lines reach the edges. */
private fun seriesBetween(series: List<Pair<Double, Double>>, x0: Double, x1: Double): List<Pair<Double, Double>> {
    val firstIn = series.indexOfFirst { it.first >= x0 }
    val lastIn = series.indexOfLast { it.first <= x1 }
    if (firstIn < 0 || lastIn < 0) return emptyList()
    val from = (firstIn - 1).coerceAtLeast(0)
    val to = (lastIn + 1).coerceAtMost(series.lastIndex)
    return if (from <= to) series.subList(from, to + 1) else emptyList()
}

/** The line under a chart in a card that says what touching it does. */
@Composable
private fun CardChartHint(mode: ChartMode, zoomable: Boolean) {
    val text = when {
        mode.expand != null && zoomable -> "Tap for full screen · pinch to zoom"
        mode.expand != null -> return
        zoomable -> "Pinch to zoom"
        else -> return
    }
    Text(
        text,
        Modifier.padding(start = 46.dp, top = 2.dp),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
    )
}

/**
 * Scatter of per-sample values over activity time (x in seconds), one dot per sample,
 * coloured by [dotColor], with an optional dashed average line.
 */
@Composable
fun DotChart(
    points: List<Pair<Double, Double>>,
    xRange: ClosedFloatingPointRange<Double>,
    ticks: List<Double>,
    dotColor: (Double) -> Color,
    tickLabel: (Double) -> String,
    valueLabel: (Double) -> String,
    modifier: Modifier = Modifier,
    average: Double? = null,
) {
    if (points.size < 2 || ticks.size < 2) {
        ChartEmpty()
        return
    }
    val mode = rememberChartMode()
    val viewport = rememberChartViewport(points)
    val groups = remember(points) { points.groupBy { dotColor(it.second) } }
    val fullSpan = (xRange.endInclusive - xRange.start).coerceAtLeast(1e-3)
    val x0 = xRange.start + fullSpan * viewport.start
    val xSpan = (fullSpan * viewport.span).coerceAtLeast(1e-3)
    val selected = viewport.selection?.let { nearest(points, xRange.start + it.x * fullSpan) }
    val lo = ticks.first()
    val hi = ticks.last()
    val colors = MaterialTheme.colorScheme
    val grid = colors.outline.copy(alpha = 0.45f)
    val cursor = colors.onSurface
    val readout = selected?.let { (x, y) ->
        ChartReadout(clockLabel(x - xRange.start), listOf(ReadoutEntry(dotColor(y), valueLabel(y))))
    }

    ChartFrame(mode, viewport, readout, cardHeight = 200.dp, modifier = modifier) { plot ->
        Row(plot.fillMaxWidth()) {
            AxisLabels(ticks.reversed().map(tickLabel))
            Canvas(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clipToBounds()
                    .chartGestures(viewport, mode, zoomInCard = true),
            ) {
                ticks.forEach { v ->
                    val y = yPos(v, lo, hi, size.height)
                    drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                }
                val x1 = x0 + xSpan
                groups.forEach { (color, group) ->
                    val offsets = group.mapNotNull { (x, y) ->
                        if (x < x0 || x > x1) null
                        else Offset(((x - x0) / xSpan * size.width).toFloat(), yPos(y, lo, hi, size.height))
                    }
                    drawPoints(offsets, PointMode.Points, color, strokeWidth = 5.dp.toPx(), cap = StrokeCap.Round)
                }
                if (average != null && average in lo..hi) {
                    val y = yPos(average, lo, hi, size.height)
                    drawLine(
                        cursor.copy(alpha = 0.85f),
                        Offset(0f, y),
                        Offset(size.width, y),
                        1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
                    )
                }
                selected?.let { (x, y) ->
                    val px = ((x - x0) / xSpan * size.width).toFloat()
                    val py = yPos(y, lo, hi, size.height)
                    drawLine(cursor.copy(alpha = 0.35f), Offset(px, 0f), Offset(px, size.height), 1.5.dp.toPx())
                    drawCircle(cursor, 5.dp.toPx(), Offset(px, py))
                    drawCircle(dotColor(y), 3.dp.toPx(), Offset(px, py))
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 46.dp, top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            (0..4).forEach { i ->
                Text(
                    clockLabel(x0 - xRange.start + xSpan * i / 4.0),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        if (!mode.fullScreen) CardChartHint(mode, zoomable = true)
    }
}

private fun clockLabel(seconds: Double): String {
    val total = seconds.roundToInt().coerceAtLeast(0)
    val h = total / 3600
    val m = total % 3600 / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%d:%02d", m, s)
}

@Composable
private fun AxisUnit(unit: String, color: Color) {
    Text(
        unit,
        modifier = Modifier.width(46.dp).padding(bottom = 2.dp),
        style = MaterialTheme.typography.labelSmall,
        color = color,
        maxLines = 1,
        textAlign = TextAlign.Center,
    )
}

internal fun chartLineColor(metric: ChartMetric): Color = when (metric) {
    ChartMetric.HEART_RATE -> Color(0xFFE24B4B)
    ChartMetric.PACE -> Color(0xFF7C8CFF)
    ChartMetric.SPEED -> Color(0xFF3583F3)
    ChartMetric.POWER -> Color(0xFFF5A524)
    ChartMetric.CADENCE -> Color(0xFF1AA6C4)
    ChartMetric.ELEVATION -> Color(0xFFC8A26A)
    ChartMetric.GRADE -> Color(0xFF8B9BB4)
    ChartMetric.TEMPERATURE -> Color(0xFF5B8C5A)
    ChartMetric.RESPIRATION -> Color(0xFF9B59B6)
    ChartMetric.STEP_LENGTH -> Color(0xFF2E6BFF)
    ChartMetric.VERTICAL_OSC -> Color(0xFFE67E22)
    ChartMetric.GROUND_CONTACT -> Color(0xFF16A085)
    ChartMetric.VERTICAL_RATIO -> Color(0xFF7F8C8D)
    ChartMetric.BALANCE -> Color(0xFF8E44AD)
    ChartMetric.GCT_BALANCE -> Color(0xFF6C5CE7)
}

private fun niceAxisTicks(series: List<Pair<Double, Double>>, metric: ChartMetric): List<Double> {
    val minV = series.minOf { it.second }
    val maxV = series.maxOf { it.second }
    val clampZero = metric == ChartMetric.SPEED || metric == ChartMetric.POWER ||
        metric == ChartMetric.HEART_RATE || metric == ChartMetric.CADENCE ||
        metric == ChartMetric.RESPIRATION || metric == ChartMetric.STEP_LENGTH ||
        metric == ChartMetric.VERTICAL_OSC || metric == ChartMetric.GROUND_CONTACT ||
        metric == ChartMetric.VERTICAL_RATIO
    return axisTicks(minV, maxV, 4, clampZero)
}

private fun valueRange(series: List<Pair<Double, Double>>): Pair<Double, Double> {
    val minV = series.minOf { it.second }
    val maxV = series.maxOf { it.second }
    val ticks = axisTicks(minV, maxV, 4)
    return ticks.first() to ticks.last()
}

private fun yPos(value: Double, minV: Double, maxV: Double, height: Float): Float {
    val span = (maxV - minV).coerceAtLeast(1e-6)
    return (height - ((value - minV) / span * height)).toFloat()
}

private fun nearest(series: List<Pair<Double, Double>>, x: Double): Pair<Double, Double>? =
    series.minByOrNull { abs(it.first - x) }

private fun formatChartTick(metric: ChartMetric, value: Double): String =
    if (metric == ChartMetric.PACE) formatChartValue(metric, value) else formatTick(value)

/**
 * Vertical bars, one per point. With [stacks], each bar is split into segments, bottom first:
 * `stacks[i]` holds bar i's segment values (summing to its point's value), drawn in
 * [stackColors] by position and named by [stackNames] when a bar is read full screen.
 * [valueFormatter] formats a read value, [yFormatter] the axis.
 */
@Composable
fun BarChart(
    points: List<TrendPoint>,
    modifier: Modifier = Modifier,
    barColor: Color? = null,
    referenceY: Double? = null,
    referenceColor: Color = Color(0xFF24357A),
    stacks: List<List<Double>>? = null,
    stackColors: List<Color> = emptyList(),
    stackNames: List<String> = emptyList(),
    yFormatter: (Double) -> String = { String.format(Locale.US, "%.0f", it) },
    valueFormatter: (Double) -> String = yFormatter,
) {
    val colors = MaterialTheme.colorScheme
    val fill = barColor ?: colors.primary
    val grid = colors.outline.copy(alpha = 0.45f)
    val cursor = colors.onSurface
    val dataMax = points.maxOfOrNull { it.value } ?: 1.0
    val maxV = remember(points, referenceY) {
        niceMax(max(dataMax, referenceY ?: 0.0).coerceAtLeast(1.0))
    }
    val ticks = remember(maxV) { (0..4).map { maxV * it / 4.0 } }
    if (points.isEmpty()) {
        ChartEmpty()
        return
    }
    val mode = rememberChartMode()
    val n = points.size
    val viewport = rememberChartViewport(points, minSpanFor(n))
    val selectedIndex = viewport.selection?.let { (it.x * n).toInt().coerceIn(0, n - 1) }
    val readout = selectedIndex?.let { i ->
        val p = points[i]
        ChartReadout(
            p.label.ifBlank { dateLabel(p.millis) },
            buildList {
                add(ReadoutEntry(null, valueFormatter(p.value)))
                stacks?.getOrNull(i)?.forEachIndexed { k, v ->
                    if (v > 0) {
                        val name = stackNames.getOrNull(k)
                        add(ReadoutEntry(stackColors.getOrElse(k) { fill }, listOfNotNull(name, valueFormatter(v)).joinToString(" ")))
                    }
                }
            },
        )
    }

    ChartFrame(mode, viewport, readout, cardHeight = 180.dp, modifier = modifier) { plot ->
        Row(plot.fillMaxWidth()) {
            AxisLabels(ticks.reversed().map(yFormatter))
            Canvas(Modifier.weight(1f).fillMaxHeight().clipToBounds().chartGestures(viewport, mode)) {
                ticks.forEach { v ->
                    val y = size.height * (1f - (v / maxV).toFloat())
                    drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                }
                val slot = size.width / (n * viewport.span)
                val gap = (slot * 0.34f).coerceIn(6f, 14f)
                val barW = (slot - gap).coerceAtLeast(4f)
                val radius = 8.dp.toPx()
                selectedIndex?.let { i ->
                    drawRect(cursor.copy(alpha = 0.08f), Offset(viewport.xOf(i.toDouble() / n, size.width), 0f), Size(slot, size.height))
                }
                points.forEachIndexed { i, p ->
                    val slotLeft = viewport.xOf(i.toDouble() / n, size.width)
                    if (slotLeft > size.width || slotLeft + slot < 0f) return@forEachIndexed
                    val h = (p.value / maxV * size.height).toFloat()
                    if (h <= 0f) return@forEachIndexed
                    val left = slotLeft + (slot - barW) / 2f
                    val segments = stacks?.getOrNull(i)
                    if (segments != null) {
                        drawStackedBar(segments, stackColors, fill, left, barW, maxV, radius)
                        return@forEachIndexed
                    }
                    val color = if (referenceY != null && referenceY > 0 && p.value >= referenceY) {
                        Color(0xFF2BB673)
                    } else {
                        fill
                    }
                    drawTopRoundedBar(color, left, size.height - h.coerceAtLeast(2f), barW, h.coerceAtLeast(2f), radius)
                }
                referenceY?.let { goal ->
                    if (goal <= 0.0) return@let
                    val y = size.height * (1f - (goal / maxV).toFloat())
                    drawLine(
                        referenceColor,
                        Offset(0f, y),
                        Offset(size.width, y),
                        2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12.dp.toPx(), 8.dp.toPx())),
                    )
                }
            }
        }
        if (mode.fullScreen) {
            PositionedXLabels(visibleIndexLabels(points.map { it.label }, viewport, centered = true))
        } else {
            ChartXLabels(points.map { it.label }, centered = true)
        }
    }
}

data class ChartLine(
    val points: List<TrendPoint>,
    val color: Color,
    val dashed: Boolean = false,
)

/**
 * Lines over evenly spaced points (one per distinct time), with optional dashed [extra] lines and
 * a [band]. [valueFormatter] formats a read value, [yFormatter] the axis.
 */
@Composable
fun LineChart(
    points: List<TrendPoint>,
    modifier: Modifier = Modifier,
    lineColor: Color? = null,
    extra: List<ChartLine> = emptyList(),
    band: Pair<List<TrendPoint>, List<TrendPoint>>? = null,
    yMin: Double? = null,
    yMax: Double? = null,
    yFormatter: (Double) -> String = { String.format(Locale.US, "%.0f", it) },
    valueFormatter: (Double) -> String = yFormatter,
) {
    val colors = MaterialTheme.colorScheme
    val stroke = lineColor ?: colors.primary
    val grid = colors.outline.copy(alpha = 0.45f)
    val cursor = colors.onSurface
    val lines = listOf(ChartLine(points, stroke)) + extra
    val allPoints = remember(points, extra, band) {
        lines.flatMap { it.points } + (band?.first.orEmpty()) + (band?.second.orEmpty())
    }
    val times = remember(allPoints) { allPoints.map { it.millis }.distinct().sorted() }
    val values = remember(allPoints) { allPoints.map { it.value } }
    val rawMin = yMin ?: values.minOrNull() ?: 0.0
    val rawMax = yMax ?: values.maxOrNull() ?: 1.0
    val ticks = remember(rawMin, rawMax, yMin, yMax) {
        if (yMin != null && yMax != null) {
            (0..4).map { yMin + (yMax - yMin) * it / 4.0 }
        } else {
            val pad = ((rawMax - rawMin) * 0.12).coerceAtLeast(if (rawMax == rawMin) 1.0 else 0.0)
            // Only data that never goes negative keeps its axis at or above zero.
            val low = if (rawMin >= 0) (rawMin - pad).coerceAtLeast(0.0) else rawMin - pad
            axisTicks(low, rawMax + pad, 4, clampZero = rawMin >= 0)
        }
    }
    val minV = ticks.first()
    val maxV = ticks.last().coerceAtLeast(minV + 1e-6)
    val labels = remember(times, allPoints) {
        val byTime = allPoints.associate { it.millis to it.label }
        times.map { byTime[it].orEmpty() }
    }
    if (times.isEmpty()) {
        ChartEmpty()
        return
    }
    val mode = rememberChartMode()
    val viewport = rememberChartViewport(times, minSpanFor(times.size))
    fun fractionOf(index: Int): Double = if (times.size <= 1) 0.5 else index.toDouble() / times.lastIndex
    val selectedIndex = viewport.selection?.let { (it.x * times.lastIndex).roundToInt().coerceIn(0, times.lastIndex) }
    val readout = selectedIndex?.let { i ->
        val t = times[i]
        val keyed = lines.size > 1 || band != null
        ChartReadout(
            labels[i].ifBlank { dateLabel(t) },
            lines.mapNotNull { line ->
                line.points.firstOrNull { it.millis == t }?.let { ReadoutEntry(line.color.takeIf { keyed }, valueFormatter(it.value)) }
            } + listOfNotNull(
                band?.let { (low, high) ->
                    val lo = low.firstOrNull { it.millis == t } ?: return@let null
                    val hi = high.firstOrNull { it.millis == t } ?: return@let null
                    ReadoutEntry(stroke.copy(alpha = 0.35f), formatRange(valueFormatter(lo.value), valueFormatter(hi.value)))
                },
            ),
        )
    }

    ChartFrame(mode, viewport, readout, cardHeight = 180.dp, modifier = modifier) { plot ->
        Row(plot.fillMaxWidth()) {
            AxisLabels(ticks.reversed().map(yFormatter))
            Canvas(Modifier.weight(1f).fillMaxHeight().clipToBounds().chartGestures(viewport, mode)) {
                ticks.forEach { v ->
                    val y = size.height * (1f - ((v - minV) / (maxV - minV)).toFloat())
                    drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                }
                fun xAt(millis: Long): Float {
                    val found = times.binarySearch(millis)
                    val i = if (found >= 0) found else (-found - 1).coerceIn(0, times.lastIndex)
                    return if (times.size == 1) size.width / 2f else viewport.xOf(fractionOf(i), size.width)
                }
                fun yAt(value: Double): Float =
                    size.height * (1f - ((value - minV) / (maxV - minV)).toFloat())
                band?.let { (low, high) ->
                    val lowBy = low.associateBy { it.millis }
                    val highBy = high.associateBy { it.millis }
                    val shared = times.filter { it in lowBy && it in highBy }
                    if (shared.size >= 2) {
                        val fill = Path()
                        shared.forEachIndexed { i, t ->
                            val x = xAt(t)
                            val y = yAt(highBy.getValue(t).value)
                            if (i == 0) fill.moveTo(x, y) else fill.lineTo(x, y)
                        }
                        shared.asReversed().forEach { t ->
                            fill.lineTo(xAt(t), yAt(lowBy.getValue(t).value))
                        }
                        fill.close()
                        drawPath(fill, stroke.copy(alpha = 0.18f))
                    }
                }
                val inView = times.indices.count { viewport.shows(fractionOf(it)) }
                lines.filter { it.points.isNotEmpty() }.forEach { line ->
                    val ordered = line.points.sortedBy { it.millis }
                    if (ordered.size == 1) {
                        drawCircle(line.color, 5.dp.toPx(), Offset(xAt(ordered[0].millis), yAt(ordered[0].value)))
                    } else {
                        val path = Path()
                        ordered.forEachIndexed { i, p ->
                            val x = xAt(p.millis)
                            val y = yAt(p.value)
                            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                        }
                        drawPath(
                            path,
                            line.color,
                            style = Stroke(
                                width = 2.5.dp.toPx(),
                                cap = StrokeCap.Round,
                                pathEffect = if (line.dashed) {
                                    PathEffect.dashPathEffect(floatArrayOf(12.dp.toPx(), 8.dp.toPx()))
                                } else {
                                    null
                                },
                            ),
                        )
                        if (inView <= 16 && !line.dashed) {
                            ordered.forEach { p ->
                                drawCircle(line.color, 3.dp.toPx(), Offset(xAt(p.millis), yAt(p.value)))
                            }
                        }
                    }
                }
                selectedIndex?.let { i ->
                    val t = times[i]
                    val x = xAt(t)
                    drawLine(cursor.copy(alpha = 0.35f), Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx())
                    lines.forEach { line ->
                        val p = line.points.firstOrNull { it.millis == t } ?: return@forEach
                        drawCircle(cursor, 5.dp.toPx(), Offset(x, yAt(p.value)))
                        drawCircle(line.color, 3.dp.toPx(), Offset(x, yAt(p.value)))
                    }
                }
            }
        }
        if (mode.fullScreen && times.size > 1) {
            PositionedXLabels(visibleIndexLabels(labels, viewport, centered = false))
        } else {
            ChartXLabels(labels)
        }
    }
}

enum class TimedChartStyle { AREA, LINE, BARS, STAGES }

/**
 * A day's samples over clock time. Full screen, zooming in draws the samples in view at full
 * detail instead of the thinned-out series the whole day uses. [valueFormatter] formats a read
 * value, [yFormatter] the axis.
 */
@Composable
fun TimedSeriesChart(
    points: List<TrendPoint>,
    modifier: Modifier = Modifier,
    style: TimedChartStyle = TimedChartStyle.AREA,
    lineColor: Color? = null,
    yMin: Double? = null,
    yMax: Double? = null,
    fromZero: Boolean = false,
    yLabels: List<String>? = null,
    stageColors: List<Color> = emptyList(),
    referenceY: Double? = null,
    referenceColor: Color = Color(0xFF24357A),
    yFormatter: (Double) -> String = { String.format(Locale.US, "%.0f", it) },
    valueFormatter: (Double) -> String = yFormatter,
) {
    val colors = MaterialTheme.colorScheme
    val stroke = lineColor ?: colors.primary
    val grid = colors.outline.copy(alpha = 0.45f)
    val cursor = colors.onSurface
    val continuous = style == TimedChartStyle.AREA || style == TimedChartStyle.LINE
    val sorted = remember(points) { points.sortedBy { it.millis } }
    val overview = remember(sorted, continuous) { if (continuous) downsampleSeries(sorted) else sorted }
    val values = remember(overview, referenceY) { overview.map { it.value } + listOfNotNull(referenceY) }
    val rawMin = yMin ?: values.minOrNull() ?: 0.0
    val rawMax = yMax ?: values.maxOrNull() ?: 1.0
    val ticks = remember(rawMin, rawMax, fromZero, yLabels, yMin, yMax) {
        when {
            yLabels != null -> yLabels.indices.map { it.toDouble() }
            yMin != null && yMax != null -> (0..4).map { yMin + (yMax - yMin) * it / 4.0 }
            fromZero -> {
                val top = niceMax(rawMax.coerceAtLeast(1.0))
                (0..4).map { top * it / 4.0 }
            }
            else -> {
                val pad = ((rawMax - rawMin) * 0.12).coerceAtLeast(if (rawMax == rawMin) 1.0 else 0.0)
                axisTicks(rawMin - pad, rawMax + pad, 4, clampZero = false)
            }
        }
    }
    if (sorted.isEmpty()) {
        ChartEmpty()
        return
    }
    val minV = if (yLabels != null) -0.5 else ticks.first()
    val maxV = if (yLabels != null) (yLabels.size - 0.5) else ticks.last().coerceAtLeast(minV + 1e-6)
    val minT = overview.first().millis
    val maxT = overview.last().millis
    val avgGap = overview.zipWithNext { a, b -> (b.millis - a.millis).coerceAtLeast(1L) }
        .takeIf { it.isNotEmpty() }?.average()?.toLong() ?: 15 * 60 * 1000L
    val endT = maxT + avgGap
    val span = (endT - minT).coerceAtLeast(1L)
    val mode = rememberChartMode()
    val viewport = rememberChartViewport(points, minSpanFor(sorted.size))
    fun fractionOf(t: Long): Double = (t - minT).toDouble() / span
    val viewStart = minT + (span * viewport.start.toDouble()).toLong()
    val viewEnd = minT + (span * viewport.end.toDouble()).toLong()
    val zoomed = viewport.zoomed
    val drawn = remember(sorted, overview, continuous, viewStart, viewEnd, zoomed) {
        if (!zoomed) {
            overview
        } else {
            val firstIn = sorted.indexOfFirst { it.millis >= viewStart }.let { if (it < 0) sorted.lastIndex else it }
            val lastIn = sorted.indexOfLast { it.millis <= viewEnd }.let { if (it < 0) 0 else it }
            val from = (firstIn - 1).coerceAtLeast(0)
            val to = (lastIn + 1).coerceAtMost(sorted.lastIndex)
            val slice = if (from <= to) sorted.subList(from, to + 1) else sorted
            if (continuous) downsampleSeries(slice) else slice
        }
    }
    // The sample being read: the nearest one on a line, the one whose bar holds the time on bars.
    val selected = viewport.selection?.let { s ->
        val t = minT + (span * s.x.toDouble()).toLong()
        val found = sorted.binarySearchBy(t) { it.millis }
        val i = if (found >= 0) {
            found
        } else {
            val after = -found - 1
            when {
                !continuous -> (after - 1).coerceIn(0, sorted.lastIndex)
                after <= 0 -> 0
                after > sorted.lastIndex -> sorted.lastIndex
                t - sorted[after - 1].millis <= sorted[after].millis - t -> after - 1
                else -> after
            }
        }
        i
    }
    val readout = selected?.let { i ->
        val p = sorted[i]
        val clock = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())
        val title = if (continuous) {
            clock.format(Instant.ofEpochMilli(p.millis))
        } else {
            val next = sorted.getOrNull(i + 1)?.millis ?: endT
            "${clock.format(Instant.ofEpochMilli(p.millis))}–${clock.format(Instant.ofEpochMilli(next))}"
        }
        val text = yLabels?.getOrNull(p.value.roundToInt()) ?: valueFormatter(p.value)
        val key = if (style == TimedChartStyle.STAGES) stageColors.getOrNull(p.value.roundToInt()) else null
        ChartReadout(title, listOf(ReadoutEntry(key, text)))
    }

    ChartFrame(
        mode,
        viewport,
        readout,
        cardHeight = if (style == TimedChartStyle.STAGES) 132.dp else 180.dp,
        modifier = modifier,
    ) { plot ->
        Row(plot.fillMaxWidth()) {
            AxisLabels(
                if (yLabels != null) yLabels.reversed() else ticks.reversed().map(yFormatter),
                // Stage names ("Awake") are wider than numeric ticks.
                width = if (yLabels != null) 60.dp else 46.dp,
                rows = yLabels != null,
            )
            Canvas(Modifier.weight(1f).fillMaxHeight().clipToBounds().chartGestures(viewport, mode)) {
                if (yLabels == null) {
                    ticks.forEach { v ->
                        val y = size.height * (1f - ((v - minV) / (maxV - minV)).toFloat())
                        drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                    }
                }
                fun xAt(t: Long): Float = viewport.xOf(fractionOf(t), size.width)
                fun yAt(value: Double): Float =
                    size.height * (1f - ((value - minV) / (maxV - minV)).toFloat())
                fun nextOf(i: Int): Long = drawn.getOrNull(i + 1)?.millis ?: endT
                selected?.takeIf { !continuous }?.let { i ->
                    val left = xAt(sorted[i].millis)
                    val right = xAt(sorted.getOrNull(i + 1)?.millis ?: endT)
                    drawRect(cursor.copy(alpha = 0.1f), Offset(left, 0f), Size((right - left).coerceAtLeast(2f), size.height))
                }
                when (style) {
                    TimedChartStyle.BARS -> {
                        drawn.forEachIndexed { i, p ->
                            val left = xAt(p.millis)
                            val right = xAt(nextOf(i))
                            if (right < 0f || left > size.width) return@forEachIndexed
                            val gap = (right - left) * 0.12f
                            val w = (right - left - gap).coerceAtLeast(1f)
                            val top = yAt(p.value).coerceAtMost(size.height - 2f)
                            val color = if (referenceY != null && referenceY > 0 && p.value >= referenceY) {
                                Color(0xFF2BB673)
                            } else {
                                stroke
                            }
                            drawTopRoundedBar(
                                color,
                                left,
                                top,
                                w,
                                size.height - top,
                                3.dp.toPx(),
                            )
                        }
                    }
                    TimedChartStyle.STAGES -> {
                        val rowH = size.height / (yLabels?.size ?: 4).coerceAtLeast(1)
                        drawn.forEachIndexed { i, p ->
                            val left = xAt(p.millis)
                            val right = xAt(nextOf(i))
                            if (right < 0f || left > size.width) return@forEachIndexed
                            val level = p.value.roundToInt().coerceIn(0, (yLabels?.size ?: 4) - 1)
                            val color = stageColors.getOrElse(level) { stroke }
                            val top = size.height - (level + 1) * rowH + rowH * 0.14f
                            drawRoundRect(
                                color,
                                Offset(left, top),
                                Size((right - left).coerceAtLeast(2f), rowH * 0.72f),
                                CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                            )
                        }
                    }
                    TimedChartStyle.AREA, TimedChartStyle.LINE -> {
                        if (drawn.size == 1) {
                            drawCircle(stroke, 5.dp.toPx(), Offset(xAt(drawn[0].millis), yAt(drawn[0].value)))
                        } else {
                            val path = Path()
                            val fill = Path()
                            drawn.forEachIndexed { i, p ->
                                val x = xAt(p.millis)
                                val y = yAt(p.value)
                                if (i == 0) {
                                    path.moveTo(x, y)
                                    fill.moveTo(x, size.height)
                                    fill.lineTo(x, y)
                                } else {
                                    path.lineTo(x, y)
                                    fill.lineTo(x, y)
                                }
                            }
                            if (style == TimedChartStyle.AREA) {
                                fill.lineTo(xAt(drawn.last().millis), size.height)
                                fill.close()
                                drawPath(
                                    fill,
                                    Brush.verticalGradient(
                                        listOf(stroke.copy(alpha = 0.28f), Color.Transparent),
                                    ),
                                )
                            }
                            drawPath(
                                path,
                                stroke,
                                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                            )
                        }
                    }
                }
                referenceY?.let { rest ->
                    val y = yAt(rest)
                    drawLine(
                        referenceColor,
                        Offset(0f, y),
                        Offset(size.width, y),
                        2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12.dp.toPx(), 8.dp.toPx())),
                    )
                }
                selected?.takeIf { continuous }?.let { i ->
                    val p = sorted[i]
                    val x = xAt(p.millis)
                    drawLine(cursor.copy(alpha = 0.35f), Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx())
                    drawCircle(cursor, 5.dp.toPx(), Offset(x, yAt(p.value)))
                    drawCircle(stroke, 3.dp.toPx(), Offset(x, yAt(p.value)))
                }
            }
        }
        PositionedXLabels(timeAxisLabels(viewStart, viewEnd), start = if (yLabels != null) 60.dp else 46.dp)
    }
}

@Composable
/** The x axis labels at [ticks] (fractions of the plot width); [start] is the y axis width, so they line up with the plot. */
internal fun PositionedXLabels(ticks: List<Pair<Float, String>>, start: Dp = 46.dp) {
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val shown = ticks.filter { it.first in -0.001f..1.001f }
    // Each label is centred on its position, and kept inside the plot so none is cut off.
    Layout(
        content = {
            shown.forEach { (_, label) ->
                Text(label, style = MaterialTheme.typography.labelSmall, color = labelColor, maxLines = 1)
            }
        },
        modifier = Modifier.fillMaxWidth().padding(start = start, top = 6.dp).height(18.dp),
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        layout(width, constraints.maxHeight) {
            placeables.forEachIndexed { i, p ->
                val frac = shown[i].first
                val x = when {
                    frac <= 0.02f -> 0
                    frac >= 0.98f -> width - p.width
                    else -> (width * frac - p.width / 2f).roundToInt()
                }
                p.placeRelative(x.coerceIn(0, (width - p.width).coerceAtLeast(0)), 0)
            }
        }
    }
}

/**
 * Labels for the points of an evenly spaced chart that are in [viewport]: the [xLabelIndices]
 * spacing over the visible ones, positioned as fractions of the plot width.
 */
internal fun visibleIndexLabels(labels: List<String>, viewport: ChartViewport, centered: Boolean): List<Pair<Float, String>> {
    val n = labels.size
    if (n == 0) return emptyList()
    fun frac(i: Int): Double = when {
        centered -> (i + 0.5) / n
        n == 1 -> 0.5
        else -> i.toDouble() / (n - 1)
    }
    val inView = labels.indices.filter { viewport.shows(frac(it)) }
    if (inView.isEmpty()) return emptyList()
    return xLabelIndices(inView.size).map { k ->
        val i = inView[k]
        viewport.xOf(frac(i), 1f) to labels[i]
    }
}

/**
 * "58–72 bpm" rather than "58 bpm–72 bpm": a unit both ends share is written once. Only a trailing
 * word without digits counts as a unit, so "7h 02m"–"8h 02m" stays whole.
 */
internal fun formatRange(low: String, high: String): String {
    val unit = high.substringAfterLast(' ', "")
    val shared = unit.isNotEmpty() && unit.none { it.isDigit() } && low.endsWith(" $unit")
    return if (shared) "${low.removeSuffix(" $unit")}–$high" else "$low–$high"
}

/** "8 Nov 2026", for points without a label of their own. */
internal fun dateLabel(millis: Long): String =
    DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault()).withZone(ZoneId.systemDefault())
        .format(Instant.ofEpochMilli(millis))

private fun timeAxisLabels(minMs: Long, maxMs: Long): List<Pair<Float, String>> {
    val fmt = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())
    val span = (maxMs - minMs).coerceAtLeast(1L)
    return (0..4).map { i ->
        val t = minMs + span * i / 4
        (i / 4f) to fmt.format(Instant.ofEpochMilli(t))
    }.distinctBy { it.second }
}

private fun downsampleSeries(points: List<TrendPoint>, max: Int = 500): List<TrendPoint> {
    if (points.size <= max) return points
    val step = (points.size - 1).toDouble() / (max - 1)
    return List(max) { i -> points[(i * step).roundToInt().coerceIn(0, points.lastIndex)] }
}

internal fun xLabelIndices(size: Int): List<Int> {
    if (size <= 0) return emptyList()
    if (size == 1) return listOf(0)
    if (size <= 7) return List(size) { it }
    val last = size - 1
    val step = last / 4.0
    // Rounding can put two of the five labels on neighbouring points (8 points: 0, 2, 4, 5, 7),
    // where they overlap; keep only labels at least most of a step apart. The last label is always
    // exactly a step after the fourth, so it is always kept.
    val kept = mutableListOf<Int>()
    (0 until 5).map { (it * step).roundToInt() }.forEach { i ->
        val previous = kept.lastOrNull()
        if (previous == null || i - previous >= step * 0.75) kept += i
    }
    return kept
}

@Composable
private fun ChartXLabels(
    labels: List<String>,
    centered: Boolean = false,
) {
    val indices = remember(labels.size) { xLabelIndices(labels.size) }
    val n = labels.size
    PositionedXLabels(
        indices.map { i ->
            val frac = when {
                n <= 1 -> 0.5f
                centered -> (i + 0.5f) / n
                else -> i.toFloat() / (n - 1)
            }
            frac to labels[i]
        },
    )
}

@Composable
fun HistogramChart(
    bins: List<HistogramBin>,
    modifier: Modifier = Modifier,
    xUnit: String = "",
) {
    val colors = MaterialTheme.colorScheme
    val grid = colors.outline.copy(alpha = 0.45f)
    val cursor = colors.onSurface
    val labelColor = colors.onSurfaceVariant
    val maxC = bins.maxOfOrNull { it.count }?.coerceAtLeast(1) ?: 1
    val maxV = niceMax(maxC.toDouble())
    val ticks = remember(maxV) { (0..4).map { maxV * it / 4.0 } }
    if (bins.isEmpty()) {
        ChartEmpty()
        return
    }
    val mode = rememberChartMode()
    val n = bins.size
    val viewport = rememberChartViewport(bins, minSpanFor(n))
    fun binColor(i: Int) = metricColor(i / max(1f, (n - 1).toFloat()))
    val selectedIndex = viewport.selection?.let { (it.x * n).toInt().coerceIn(0, n - 1) }
    val readout = selectedIndex?.let { i ->
        val b = bins[i]
        ChartReadout(
            // Bin labels already end in the unit ("17–23 km").
            if (xUnit.isBlank() || b.label.endsWith(xUnit)) b.label else "${b.label} $xUnit",
            listOf(ReadoutEntry(binColor(i), if (b.count == 1) "1 activity" else "${b.count} activities")),
        )
    }

    ChartFrame(mode, viewport, readout, cardHeight = 160.dp, modifier = modifier) { plot ->
        Row(plot.fillMaxWidth()) {
            AxisLabels(ticks.reversed().map { String.format(Locale.US, "%.0f", it) })
            Canvas(Modifier.weight(1f).fillMaxHeight().clipToBounds().chartGestures(viewport, mode)) {
                ticks.forEach { v ->
                    val y = size.height * (1f - (v / maxV).toFloat())
                    drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                }
                val slot = size.width / (n * viewport.span)
                val gap = (slot * 0.28f).coerceIn(4f, 10f)
                val barW = (slot - gap).coerceAtLeast(3f)
                val radius = 6.dp.toPx()
                selectedIndex?.let { i ->
                    drawRect(cursor.copy(alpha = 0.08f), Offset(viewport.xOf(i.toDouble() / n, size.width), 0f), Size(slot, size.height))
                }
                bins.forEachIndexed { i, b ->
                    val slotLeft = viewport.xOf(i.toDouble() / n, size.width)
                    if (slotLeft > size.width || slotLeft + slot < 0f) return@forEachIndexed
                    val h = (b.count / maxV * size.height).toFloat()
                    if (h <= 0f) return@forEachIndexed
                    drawTopRoundedBar(
                        binColor(i),
                        slotLeft + (slot - barW) / 2f,
                        size.height - h.coerceAtLeast(2f),
                        barW,
                        h.coerceAtLeast(2f),
                        radius,
                    )
                }
            }
        }
        val binLabels = bins.map { it.label.substringBefore(' ') }
        if (mode.fullScreen) {
            PositionedXLabels(visibleIndexLabels(binLabels, viewport, centered = true))
        } else {
            ChartXLabels(binLabels, centered = true)
        }
        if (xUnit.isNotBlank()) {
            Text(
                xUnit,
                modifier = Modifier.fillMaxWidth().padding(start = 40.dp, top = 2.dp),
                style = MaterialTheme.typography.labelSmall,
                color = labelColor,
                textAlign = TextAlign.End,
            )
        }
    }
}

/**
 * One dot per activity. [xFormatter] labels x values (full screen only), [yFormatter] the y axis,
 * [yValueFormatter] a read y value.
 */
@Composable
fun ScatterChart(
    points: List<ScatterPoint>,
    modifier: Modifier = Modifier,
    xFormatter: (Double) -> String = ::formatTick,
    yFormatter: (Double) -> String = ::formatTick,
    yValueFormatter: (Double) -> String = yFormatter,
) {
    val colors = MaterialTheme.colorScheme
    val grid = colors.outline.copy(alpha = 0.45f)
    val cursor = colors.onSurface
    val minX = points.minOfOrNull { it.x } ?: 0.0
    val maxX = points.maxOfOrNull { it.x } ?: 1.0
    val minY = points.minOfOrNull { it.y } ?: 0.0
    val maxY = points.maxOfOrNull { it.y } ?: 1.0
    val yTicks = remember(minY, maxY) { axisTicks(minY, maxY, 4) }
    // Dots and grid lines share the ticks' range, so both line up with the axis labels.
    val yLow = yTicks.first()
    val ySpan = (yTicks.last() - yLow).coerceAtLeast(1e-6)
    val xSpan = (maxX - minX).coerceAtLeast(1e-6)
    if (points.size < 2) {
        ChartEmpty("Need more activities")
        return
    }
    val mode = rememberChartMode()
    val viewport = rememberChartViewport(points)
    var plotSize by remember { mutableStateOf(IntSize.Zero) }
    fun xPx(p: ScatterPoint, width: Float): Float = viewport.xOf((p.x - minX) / xSpan, width - 16f) + 8f
    fun yPx(p: ScatterPoint, height: Float): Float = (height * (1.0 - (p.y - yLow) / ySpan)).toFloat()
    // The dot nearest the finger on screen.
    val selected = viewport.selection?.takeIf { plotSize.width > 0 }?.let { s ->
        val w = plotSize.width.toFloat()
        val h = plotSize.height.toFloat()
        val fx = viewport.xOf(s.x.toDouble(), w)
        val fy = s.y * h
        points.minByOrNull { p ->
            val dx = xPx(p, w) - fx
            val dy = yPx(p, h) - fy
            dx * dx + dy * dy
        }
    }
    val readout = selected?.let { p ->
        ChartReadout(
            p.type.displayName,
            listOf(ReadoutEntry(null, xFormatter(p.x)), ReadoutEntry(null, yValueFormatter(p.y))),
        )
    }

    ChartFrame(mode, viewport, readout, cardHeight = 180.dp, modifier = modifier) { plot ->
        Row(plot.fillMaxWidth()) {
            AxisLabels(yTicks.reversed().map(yFormatter))
            Canvas(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clipToBounds()
                    .onSizeChanged { plotSize = it }
                    .chartGestures(viewport, mode),
            ) {
                yTicks.forEach { v ->
                    val y = size.height * (1f - ((v - yLow) / ySpan).toFloat())
                    drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                }
                points.forEach { p ->
                    drawCircle(p.type.colorArgb.toComposeColor(), 2.dp.toPx(), Offset(xPx(p, size.width), yPx(p, size.height)))
                }
                selected?.let { p ->
                    val center = Offset(xPx(p, size.width), yPx(p, size.height))
                    drawCircle(cursor, 6.dp.toPx(), center)
                    drawCircle(p.type.colorArgb.toComposeColor(), 4.dp.toPx(), center)
                }
            }
        }
        if (mode.fullScreen) {
            val x0 = minX + xSpan * viewport.start
            val x1 = minX + xSpan * viewport.end
            PositionedXLabels((0..4).map { i -> (i / 4f) to xFormatter(x0 + (x1 - x0) * i / 4.0) }, start = 46.dp)
        }
    }
}

/**
 * Y axis labels, top to bottom. Spread from the top edge to the bottom one, like grid lines; with
 * [rows], centred on equal rows instead, for charts whose labels name bands (sleep stages).
 */
@Composable
internal fun AxisLabels(
    labels: List<String>,
    color: Color = Color.Unspecified,
    alignEnd: Boolean = true,
    width: Dp = 46.dp,
    rows: Boolean = false,
) {
    val labelColor = if (color == Color.Unspecified) MaterialTheme.colorScheme.onSurfaceVariant else color
    if (rows) {
        Column(Modifier.width(width).fillMaxHeight().padding(horizontal = 4.dp)) {
            labels.forEach {
                Box(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = if (alignEnd) Alignment.CenterEnd else Alignment.CenterStart,
                ) {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = labelColor, maxLines = 1)
                }
            }
        }
        return
    }
    Column(
        Modifier.width(width).fillMaxHeight().padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start,
    ) {
        labels.forEach {
            Text(
                it,
                style = MaterialTheme.typography.labelSmall,
                color = labelColor,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun ChartEmpty(message: String = "No data") {
    Box(
        Modifier.fillMaxWidth().height(120.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
}

/** One bar of [BarChart]'s stacked mode: segments bottom up, only the topmost one rounded. */
private fun DrawScope.drawStackedBar(
    segments: List<Double>,
    colors: List<Color>,
    fallback: Color,
    left: Float,
    width: Float,
    maxV: Double,
    radius: Float,
) {
    val top = segments.indexOfLast { it > 0.0 }
    var bottom = size.height
    segments.forEachIndexed { k, value ->
        if (value <= 0.0) return@forEachIndexed
        val h = (value / maxV * size.height).toFloat()
        val color = colors.getOrNull(k) ?: fallback
        if (k == top) {
            drawTopRoundedBar(color, left, bottom - h, width, h, radius)
        } else {
            drawRect(color, Offset(left, bottom - h), Size(width, h))
        }
        bottom -= h
    }
}

private fun DrawScope.drawTopRoundedBar(
    color: Color,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    radius: Float,
) {
    val r = radius.coerceAtMost(width / 2f).coerceAtMost(height)
    val path = Path().apply {
        moveTo(left, top + height)
        lineTo(left, top + r)
        quadraticTo(left, top, left + r, top)
        lineTo(left + width - r, top)
        quadraticTo(left + width, top, left + width, top + r)
        lineTo(left + width, top + height)
        close()
    }
    drawPath(path, color)
}

internal fun niceMax(raw: Double): Double {
    if (raw <= 0.0) return 1.0
    val mag = 10.0.pow(floor(log10(raw)))
    val n = raw / mag
    val nice = when {
        n <= 1.0 -> 1.0
        n <= 2.0 -> 2.0
        n <= 5.0 -> 5.0
        else -> 10.0
    }
    return nice * mag
}

internal fun axisTicks(minV: Double, maxV: Double, count: Int, clampZero: Boolean = false): List<Double> {
    val lo = if (clampZero) minV.coerceAtLeast(0.0) else minV
    val hi = maxV.coerceAtLeast(lo + 1e-6)
    if (hi <= lo) return listOf(lo)
    val span = niceNum(hi - lo, round = false)
    val step = niceNum(span / count, round = true).coerceAtLeast(1e-6)
    var start = floor(lo / step) * step
    if (clampZero) start = start.coerceAtLeast(0.0)
    val end = ceil(hi / step) * step
    val ticks = ArrayList<Double>(count + 2)
    var v = start
    var i = 0
    while (v <= end + step * 0.5 && i < 12) {
        ticks += v
        v += step
        i++
    }
    if (ticks.size < 2) ticks += start + step
    return ticks
}

private fun niceNum(range: Double, round: Boolean): Double {
    if (range <= 0.0) return 1.0
    val exp = floor(log10(range))
    val frac = range / 10.0.pow(exp)
    val nice = if (round) {
        when {
            frac < 1.5 -> 1.0
            frac < 3.0 -> 2.0
            frac < 7.0 -> 5.0
            else -> 10.0
        }
    } else {
        when {
            frac <= 1.0 -> 1.0
            frac <= 2.0 -> 2.0
            frac <= 5.0 -> 5.0
            else -> 10.0
        }
    }
    return nice * 10.0.pow(exp)
}

internal fun formatTick(value: Double): String {
    val abs = kotlin.math.abs(value)
    return when {
        abs >= 100 -> String.format(Locale.US, "%.0f", value)
        abs >= 10 -> String.format(Locale.US, "%.0f", value)
        else -> String.format(Locale.US, "%.1f", value)
    }
}
