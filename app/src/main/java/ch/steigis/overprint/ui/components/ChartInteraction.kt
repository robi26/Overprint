package ch.steigis.overprint.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measured
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.VerticalAlignmentLine
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** True inside the full screen view of a [ChartCard], where charts fill the screen and can be zoomed and read. */
internal val LocalChartFullScreen = staticCompositionLocalOf { false }

/**
 * The [ChartCard] a chart sits in. Charts register with it, so only cards holding a chart show the
 * expand button, and a tap on a chart calls [expand] to open the card full screen.
 */
@Stable
internal class ChartHost(val expand: () -> Unit) {
    var charts by mutableIntStateOf(0)
}

internal val LocalChartHost = staticCompositionLocalOf<ChartHost?> { null }

/** How a chart is shown: in a card, where a tap calls [expand], or [fullScreen]. */
@Stable
internal class ChartMode(val fullScreen: Boolean, val expand: (() -> Unit)?)

@Composable
internal fun rememberChartMode(): ChartMode {
    val fullScreen = LocalChartFullScreen.current
    val host = LocalChartHost.current
    if (host != null && !fullScreen) {
        DisposableEffect(host) {
            host.charts++
            onDispose { host.charts-- }
        }
    }
    return remember(fullScreen, host) { ChartMode(fullScreen, host?.expand?.takeIf { !fullScreen }) }
}

/**
 * The visible part of a chart's x range, [start]..[end] as fractions of the whole range, and the
 * point being read. [minSpan] is the narrowest window zooming in allows.
 */
@Stable
internal class ChartViewport(private val minSpan: Float = 0.05f) {
    var start by mutableFloatStateOf(0f)
        private set
    var end by mutableFloatStateOf(1f)
        private set

    /** The point being read: x as a fraction of the whole x range, y of the plot height from the top. */
    var selection by mutableStateOf<Offset?>(null)

    val span: Float get() = end - start
    val zoomed: Boolean get() = span < 0.999f
    val canZoomIn: Boolean get() = span > minSpan + 0.001f

    fun reset() {
        start = 0f
        end = 1f
        selection = null
    }

    fun transform(focusPx: Float, widthPx: Float, panPx: Float, zoom: Float) {
        val (s, e) = zoomWindow(start, end, focusPx, widthPx, panPx, zoom, minSpan)
        start = s
        end = e
    }

    /** The fraction of the whole x range under [px] on a plot [widthPx] wide. */
    fun fractionAt(px: Float, widthPx: Float): Float =
        start + (px / widthPx.coerceAtLeast(1f)).coerceIn(0f, 1f) * span

    /** Where [fraction] of the whole x range lands on a plot [widthPx] wide; outside 0..width when off screen. */
    fun xOf(fraction: Double, widthPx: Float): Float = ((fraction - start) / span * widthPx).toFloat()

    fun shows(fraction: Double): Boolean = fraction >= start - 1e-6 && fraction <= end + 1e-6

    companion object {
        fun saver(minSpan: Float): Saver<ChartViewport, List<Float>> = Saver(
            save = { listOf(it.start, it.end) },
            restore = { (s, e) -> ChartViewport(minSpan).apply { start = s; end = e } },
        )
    }
}

/** The narrowest window for a chart of [points] evenly spaced points: about three of them. */
internal fun minSpanFor(points: Int): Float = if (points <= 3) 1f else (3f / points).coerceIn(0.01f, 1f)

@Composable
internal fun rememberChartViewport(key: Any?, minSpan: Float = 0.05f): ChartViewport =
    // Saved, so turning the phone keeps the zoom.
    rememberSaveable(key, minSpan, saver = ChartViewport.saver(minSpan)) { ChartViewport(minSpan) }

/**
 * Pinch and pan maths for [ChartViewport]: zooms around [focusPx] and moves by [panPx], keeping the
 * window within the whole range and at least [minSpan] wide. All values are fractions of the range.
 */
internal fun zoomWindow(
    start: Float,
    end: Float,
    focusPx: Float,
    widthPx: Float,
    panPx: Float,
    zoom: Float,
    minSpan: Float = 0.05f,
): Pair<Float, Float> {
    val w = widthPx.coerceAtLeast(1f)
    val span = (end - start).coerceIn(minSpan, 1f)
    val zooming = abs(zoom - 1f) > 0.001f
    val newSpan = if (zooming) (span / zoom).coerceIn(minSpan, 1f) else span
    val focus = (focusPx / w).coerceIn(0f, 1f)
    val focusX = start + span * focus
    var nextStart = focusX - newSpan * focus
    var nextEnd = nextStart + newSpan
    if (newSpan < 0.999f) {
        val panFrac = -panPx / w * newSpan
        nextStart += panFrac
        nextEnd += panFrac
    }
    if (nextStart < 0f) {
        nextEnd -= nextStart
        nextStart = 0f
    }
    if (nextEnd > 1f) {
        nextStart -= nextEnd - 1f
        nextEnd = 1f
    }
    val clampedStart = nextStart.coerceIn(0f, 1f - minSpan)
    return clampedStart to nextEnd.coerceIn(clampedStart + minSpan, 1f)
}

private enum class GestureStart { TAP, HOLD, DRAG, PINCH, NONE }

/**
 * Touch handling for a chart's plot. In a card a tap opens the chart full screen; with [zoomInCard]
 * a pinch zooms it in place. Full screen:
 * - a tap reads the point under the finger, a second tap soon after resets the zoom;
 * - dragging reads values as the finger moves, or scrolls when zoomed in;
 * - touching and holding, then dragging, always reads values;
 * - two fingers zoom and scroll.
 * Vertical drags are left alone so the page around the chart still scrolls.
 */
internal fun Modifier.chartGestures(
    viewport: ChartViewport,
    mode: ChartMode,
    zoomInCard: Boolean = false,
): Modifier {
    val zoomable = mode.fullScreen || zoomInCard
    if (!zoomable && mode.expand == null) return this
    return pointerInput(viewport, mode, zoomInCard) {
        var lastTapMillis = 0L
        fun read(position: Offset) {
            viewport.selection = Offset(
                viewport.fractionAt(position.x, size.width.toFloat()),
                (position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f),
            )
        }

        suspend fun AwaitPointerEventScope.pinch() {
            while (true) {
                val event = awaitPointerEvent()
                if (event.changes.none { it.pressed }) return
                viewport.transform(
                    event.calculateCentroid(useCurrent = false).x,
                    size.width.toFloat(),
                    event.calculatePan().x,
                    event.calculateZoom(),
                )
                event.changes.forEach { it.consume() }
            }
        }

        suspend fun AwaitPointerEventScope.follow(pointer: PointerInputChange, onMove: (PointerInputChange) -> Unit) {
            while (true) {
                val event = awaitPointerEvent()
                if (event.changes.count { it.pressed } > 1) {
                    if (zoomable) pinch()
                    return
                }
                val change = event.changes.firstOrNull { it.id == pointer.id } ?: return
                if (!change.pressed) return
                onMove(change)
                change.consume()
            }
        }

        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val slop = viewConfiguration.touchSlop
            val start = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                var result: GestureStart? = null
                while (result == null) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id }
                    result = when {
                        event.changes.count { it.pressed } > 1 -> GestureStart.PINCH
                        change == null || change.isConsumed -> GestureStart.NONE
                        !change.pressed -> {
                            change.consume()
                            GestureStart.TAP
                        }
                        else -> {
                            val moved = change.position - down.position
                            when {
                                moved.getDistance() <= slop -> null
                                abs(moved.x) > abs(moved.y) -> GestureStart.DRAG
                                else -> GestureStart.NONE
                            }
                        }
                    }
                }
                result
            } ?: GestureStart.HOLD

            when (start) {
                GestureStart.TAP -> if (!mode.fullScreen) {
                    mode.expand?.invoke()
                } else {
                    val now = down.uptimeMillis
                    if (viewport.zoomed && now - lastTapMillis < viewConfiguration.doubleTapTimeoutMillis) {
                        viewport.reset()
                        lastTapMillis = 0L
                    } else {
                        read(down.position)
                        lastTapMillis = now
                    }
                }
                GestureStart.HOLD -> if (mode.fullScreen) {
                    read(down.position)
                    follow(down) { read(it.position) }
                }
                GestureStart.DRAG -> when {
                    mode.fullScreen && !viewport.zoomed -> follow(down) { read(it.position) }
                    zoomable && viewport.zoomed -> follow(down) { change ->
                        viewport.transform(change.position.x, size.width.toFloat(), change.positionChange().x, 1f)
                    }
                    else -> Unit
                }
                GestureStart.PINCH -> if (zoomable) pinch()
                GestureStart.NONE -> Unit
            }
        }
    }
}

/** One value in a chart's readout: a coloured key, when there is more than one series, and the text. */
internal data class ReadoutEntry(val color: Color?, val text: String)

/** What the point being read shows: where it is ([title]) and the values there. */
internal data class ChartReadout(val title: String, val entries: List<ReadoutEntry>)

/** Marks the chart in a full screen card, so [FullScreenChartColumn] gives it the screen's height. */
internal object ChartFill

/**
 * The frame every chart draws in. In a card: [content] with the plot [cardHeight] tall. Full
 * screen: the readout of the selected point on top, the plot as tall as the screen allows, and a
 * line on how to zoom and read, with a reset once zoomed in.
 */
@Composable
internal fun ChartFrame(
    mode: ChartMode,
    viewport: ChartViewport?,
    readout: ChartReadout?,
    cardHeight: Dp,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.(plot: Modifier) -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .then(if (mode.fullScreen) Modifier.layoutId(ChartFill) else Modifier),
    ) {
        if (mode.fullScreen) ReadoutRow(readout)
        val plot = if (mode.fullScreen) Modifier.weight(1f) else Modifier.height(cardHeight)
        content(plot)
        if (mode.fullScreen && viewport != null) GestureHint(viewport)
    }
}

@Composable
private fun ReadoutRow(readout: ChartReadout?) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .padding(start = 46.dp, bottom = 6.dp)
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (readout == null) {
            Text(
                "Tap or drag across the chart for exact values",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
            return@Row
        }
        Text(readout.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        readout.entries.forEach { entry ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (entry.color != null) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(entry.color))
                }
                Text(entry.text, style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun GestureHint(viewport: ChartViewport) {
    Row(
        Modifier.fillMaxWidth().padding(start = 46.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (viewport.zoomed) {
                "Drag to scroll · hold, then drag to read values"
            } else {
                "Pinch to zoom · drag to read values"
            },
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (viewport.zoomed) {
            TextButton(onClick = { viewport.reset() }) { Text("Reset") }
        }
        // Zoom around the middle, or around the point being read.
        val focus = viewport.selection?.x?.let { ((it - viewport.start) / viewport.span).coerceIn(0f, 1f) } ?: 0.5f
        IconButton(onClick = { viewport.transform(focus, 1f, 0f, 1f / 1.5f) }, enabled = viewport.zoomed) {
            Icon(Icons.Filled.ZoomOut, contentDescription = "Zoom out")
        }
        IconButton(onClick = { viewport.transform(focus, 1f, 0f, 1.5f) }, enabled = viewport.canZoomIn) {
            Icon(Icons.Filled.ZoomIn, contentDescription = "Zoom in")
        }
    }
}

/**
 * A [ChartCard] full screen: its [title] in a top bar with a close button, then its headline,
 * subtitle and [content]. Charts in it get the screen's height; the rest scrolls when it does not
 * fit (see [FullScreenChartColumn]).
 */
@Composable
internal fun ChartFullScreen(
    title: String,
    headline: String?,
    subtitle: String?,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val colors = MaterialTheme.colorScheme
        Surface(Modifier.fillMaxSize(), color = colors.surface) {
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
                // A phone on its side: the headline moves into the top bar to leave the chart room.
                val compact = maxHeight < 480.dp
                Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Filled.Close, contentDescription = "Close full screen")
                        }
                        Text(
                            title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                        if (compact && !headline.isNullOrBlank()) {
                            Text(
                                headline,
                                style = MaterialTheme.typography.titleLarge,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                    FullScreenBody(compact, headline, subtitle, content)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.FullScreenBody(
    compact: Boolean,
    headline: String?,
    subtitle: String?,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        val padding = if (compact) 4.dp else 12.dp
        val scroll = rememberScrollState()
        // Where the chart starts, when what is above it pushes it partly off screen.
        var chartTop by remember { mutableIntStateOf(0) }
        LaunchedEffect(compact, chartTop) {
            // On a phone turned on its side, open at the chart; the rows above stay a swipe away.
            if (compact && chartTop > 0 && scroll.value == 0) scroll.scrollTo(chartTop)
        }
        FullScreenChartColumn(
            viewportHeight = maxHeight - padding * 2,
            onChartOffscreen = { chartTop = it },
            modifier = Modifier
                .verticalScroll(scroll)
                .padding(horizontal = 16.dp, vertical = padding),
        ) {
            if (!compact && !headline.isNullOrBlank()) {
                Text(headline, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            CompositionLocalProvider(
                LocalChartFullScreen provides true,
                LocalChartHost provides null,
            ) {
                content()
            }
        }
    }
}

/**
 * Stacks the card's parts like a Column. Charts (marked [ChartFill]) share what height is left of
 * [viewportHeight], but never get less than most of it: when the rest does not leave that, the
 * chart keeps its size and the whole column scrolls instead.
 */
@Composable
private fun FullScreenChartColumn(
    viewportHeight: Dp,
    onChartOffscreen: (top: Int) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Layout(content = { FullScreenColumnScope.content() }, modifier = modifier) { measurables, constraints ->
        val width = constraints.maxWidth
        val viewport = viewportHeight.roundToPx().coerceAtLeast(1)
        val gap = 8.dp.roundToPx()
        val placeables = arrayOfNulls<Placeable>(measurables.size)
        val loose = Constraints(maxWidth = width, maxHeight = viewport)
        measurables.forEachIndexed { i, m ->
            if (m.layoutId != ChartFill) placeables[i] = m.measure(loose)
        }
        val fills = measurables.indices.filter { measurables[it].layoutId == ChartFill }
        val gaps = gap * (measurables.size - 1).coerceAtLeast(0)
        val used = placeables.sumOf { it?.height ?: 0 } + gaps
        if (fills.isNotEmpty()) {
            val minimum = min(viewport, max((viewport * 0.75f).toInt(), 260.dp.roundToPx()))
            val each = max(minimum / fills.size, (viewport - used) / fills.size)
            fills.forEach { i ->
                placeables[i] = measurables[i].measure(Constraints(minWidth = width, maxWidth = width, minHeight = each, maxHeight = each))
            }
        }
        val all = placeables.map { it!! }
        val height = all.sumOf { it.height } + gaps
        // The first chart's top, reported when the column is taller than the screen.
        var firstChartTop = 0
        var y = 0
        all.forEachIndexed { i, p ->
            if (firstChartTop == 0 && i in fills) firstChartTop = y
            y += p.height + gap
        }
        onChartOffscreen(if (height > viewport) firstChartTop else 0)
        layout(width, height) {
            var top = 0
            all.forEach {
                it.placeRelative(0, top)
                top += it.height + gap
            }
        }
    }
}

/**
 * The card content's [ColumnScope] in [FullScreenChartColumn]: it lays out its children itself,
 * so weights and alignments in it are ignored.
 */
private object FullScreenColumnScope : ColumnScope {
    override fun Modifier.weight(weight: Float, fill: Boolean): Modifier = this
    override fun Modifier.align(alignment: Alignment.Horizontal): Modifier = this
    override fun Modifier.alignBy(alignmentLine: VerticalAlignmentLine): Modifier = this
    override fun Modifier.alignBy(alignmentLineBlock: (Measured) -> Int): Modifier = this
}
