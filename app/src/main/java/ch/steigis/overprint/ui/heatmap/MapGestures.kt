package ch.steigis.overprint.ui.heatmap

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import kotlin.math.abs
import kotlin.math.pow

/**
 * The double tap zooms known from Google Maps, both with one finger:
 * - a plain double tap zooms in one level around the tapped point;
 * - "double tap, then hold and drag": the second tap stays down and the finger's vertical travel
 *   zooms in (dragging down) and out (dragging up) around the tapped point, so the map stays where
 *   the finger is. The drag only starts once the finger has moved past the touch slop, so a resting
 *   finger's jitter does not zoom.
 *
 * [onActive] reports while the second tap is held, so the caller's own panning can stand back; the
 * pointer changes are not consumed, so a second finger landing mid-drag ends this gesture and hands
 * over to the caller's pinch. [onZoom] receives the zoom factor for the movement since the last
 * callback (the factor [MapCamera.zoomBy] takes) together with the point to keep under the finger.
 */
internal suspend fun PointerInputScope.detectDoubleTapDragZoom(
    onActive: (Boolean) -> Unit,
    onZoom: (factor: Float, focus: Offset) -> Unit,
) {
    awaitEachGesture {
        // First tap: one finger, down and up again in place, so that a pan or a two-finger tap does
        // not count as a tap.
        val firstDown = awaitFirstDown(requireUnconsumed = false)
        val firstUp = awaitSingleFingerUp(firstDown) ?: return@awaitEachGesture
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

        // The finger is held down now: once it has moved past the slop, vertical movement zooms.
        onActive(true)
        try {
            val id = secondDown.id
            val slop = viewConfiguration.touchSlop
            var dragging = false
            var lastY = secondDown.position.y
            while (true) {
                val event = awaitPointerEvent()
                // Another finger: this is a pinch now, which the caller handles.
                if (event.changes.any { it.id != id && it.pressed }) break
                val change = event.changes.firstOrNull { it.id == id } ?: break
                if (!change.pressed) {
                    val quick = change.uptimeMillis - secondDown.uptimeMillis <= viewConfiguration.longPressTimeoutMillis
                    if (!dragging && quick && !change.isConsumed) onZoom(DOUBLE_TAP_ZOOM_FACTOR, secondDown.position)
                    break
                }
                if (!dragging && abs(change.position.y - secondDown.position.y) > slop) {
                    dragging = true
                    lastY = change.position.y
                }
                if (dragging) {
                    val dy = change.position.y - lastY
                    lastY = change.position.y
                    if (dy != 0f) onZoom(dragZoomFactor(dy, size.height.toFloat()), secondDown.position)
                }
            }
        } finally {
            onActive(false)
        }
    }
}

/**
 * Waits until [down]'s pointer goes up and returns that change, or null when another finger touched
 * down meanwhile or the pointer went away.
 */
private suspend fun AwaitPointerEventScope.awaitSingleFingerUp(down: PointerInputChange): PointerInputChange? {
    while (true) {
        val event = awaitPointerEvent()
        if (event.changes.any { it.id != down.id && it.pressed }) return null
        val change = event.changes.firstOrNull { it.id == down.id } ?: return null
        if (!change.pressed) return change.takeUnless { it.isConsumed }
    }
}

/** The zoom of a plain double tap: one level in. */
private const val DOUBLE_TAP_ZOOM_FACTOR = 2f

/** Zoom levels a finger covers while it travels one viewport height in the double-tap-and-drag zoom. */
private const val DRAG_ZOOM_LEVELS = 2.0

/**
 * Zoom factor for a vertical drag of [dyPx] (positive downwards) in a viewport [viewportHeightPx]
 * tall: dragging down zooms in, dragging up zooms out, as in Google Maps, and a full viewport height
 * is [DRAG_ZOOM_LEVELS] levels, which is roughly what Google Maps does.
 */
internal fun dragZoomFactor(dyPx: Float, viewportHeightPx: Float): Float {
    val height = viewportHeightPx.coerceAtLeast(1f)
    return 2.0.pow(DRAG_ZOOM_LEVELS * dyPx / height).toFloat()
}
