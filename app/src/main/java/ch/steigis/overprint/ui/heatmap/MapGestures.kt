package ch.steigis.overprint.ui.heatmap

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.pow

/**
 * The "double tap, then hold and drag" zoom known from Google Maps: the second tap stays down and
 * the finger's vertical travel zooms in (dragging up) and out (dragging down) around the point that
 * was tapped, so the map stays where the finger is.
 *
 * [onActive] reports while the drag phase runs, so the caller's own panning can stand back; [onZoom]
 * receives the zoom factor for the movement since the last callback (the factor [MapCamera.zoomBy]
 * takes) together with the point to keep under the finger. A plain double tap without a drag calls
 * back with nothing but the two [onActive] calls, i.e. it changes nothing.
 */
internal suspend fun PointerInputScope.detectDoubleTapDragZoom(
    onActive: (Boolean) -> Unit,
    onZoom: (factor: Float, focus: Offset) -> Unit,
) {
    awaitEachGesture {
        // First tap: down and up again in place, so that a pan does not count as a tap.
        val firstDown = awaitFirstDown(requireUnconsumed = false)
        val firstUp = waitForUpOrCancellation() ?: return@awaitEachGesture
        val tapped = (firstUp.position - firstDown.position).getDistance() <= viewConfiguration.touchSlop &&
            firstUp.uptimeMillis - firstDown.uptimeMillis <= viewConfiguration.longPressTimeoutMillis
        if (!tapped) return@awaitEachGesture

        // Second tap: soon enough after the first one and near it, within a touch target (48 dp) -
        // about as far as a double tap is allowed to wander.
        val maxDistance = viewConfiguration.minimumTouchTargetSize.width.toPx()
        val secondDown = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) {
            val minUptime = firstUp.uptimeMillis + viewConfiguration.doubleTapMinTimeMillis
            var down: PointerInputChange
            do {
                down = awaitFirstDown(requireUnconsumed = false)
            } while (down.uptimeMillis < minUptime)
            down.takeIf { (it.position - firstUp.position).getDistance() <= maxDistance }
        } ?: return@awaitEachGesture

        // The finger is held down now: every movement while it stays down zooms.
        onActive(true)
        try {
            val id = secondDown.id
            var lastY = secondDown.position.y
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == id } ?: break
                if (!change.pressed) break
                val dy = change.position.y - lastY
                lastY = change.position.y
                if (dy != 0f) onZoom(dragZoomFactor(dy, size.height.toFloat()), secondDown.position)
                change.consume()
            }
        } finally {
            onActive(false)
        }
    }
}

/** Zoom levels a finger covers while it travels one viewport height in the double-tap-and-drag zoom. */
private const val DRAG_ZOOM_LEVELS = 2.0

/**
 * Zoom factor for a vertical drag of [dyPx] (positive downwards) in a viewport [viewportHeightPx]
 * tall: dragging up zooms in, dragging down zooms out, and a full viewport height is
 * [DRAG_ZOOM_LEVELS] levels, which is roughly what Google Maps does.
 */
internal fun dragZoomFactor(dyPx: Float, viewportHeightPx: Float): Float {
    val height = viewportHeightPx.coerceAtLeast(1f)
    return 2.0.pow(-DRAG_ZOOM_LEVELS * dyPx / height).toFloat()
}
