package ch.steigis.overprint

import androidx.compose.ui.geometry.Offset
import ch.steigis.overprint.ui.heatmap.MapCamera
import ch.steigis.overprint.ui.heatmap.dragZoomFactor
import ch.steigis.overprint.ui.heatmap.geoToScreen
import ch.steigis.overprint.ui.heatmap.screenToGeo
import ch.steigis.overprint.ui.heatmap.zoomBy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DoubleTapDragZoomTest {
    private val width = 1000f
    private val height = 2000f
    private val focus = Offset(300f, 700f)
    private val start = MapCamera(47.0, 8.0, 12.0)

    @Test
    fun aDragOfOneViewportHeightIsTwoZoomLevels() {
        assertEquals(0.25f, dragZoomFactor(height, height), 1e-6f)
        assertEquals(2f, dragZoomFactor(-height / 2f, height), 1e-6f)
    }

    @Test
    fun draggingUpZoomsInAndDraggingDownZoomsOut() {
        assertTrue(dragZoomFactor(-100f, height) > 1f)
        assertTrue(dragZoomFactor(100f, height) < 1f)
        assertEquals(1f, dragZoomFactor(0f, height), 1e-6f)
    }

    @Test
    fun theSameDragZoomsFartherOnAShorterViewport() {
        assertTrue(dragZoomFactor(-100f, 1000f) > dragZoomFactor(-100f, 2000f))
    }

    @Test
    fun anEmptyViewportDoesNotBlowUp() {
        assertTrue(dragZoomFactor(-50f, 0f).isFinite())
    }

    @Test
    fun zoomingEventByEventLandsWhereOneBigDragWould() {
        val stepwise = listOf(30f, 120f, -45f, 15f).fold(start) { camera, dy ->
            camera.zoomBy(dragZoomFactor(dy, height), focus.x, focus.y, width, height)
        }
        val inOneGo = start.zoomBy(dragZoomFactor(120f, height), focus.x, focus.y, width, height)

        assertEquals(inOneGo.zoom, stepwise.zoom, 1e-6)
        assertEquals(inOneGo.centerLat, stepwise.centerLat, 1e-6)
        assertEquals(inOneGo.centerLon, stepwise.centerLon, 1e-6)
    }

    @Test
    fun theTappedPointStaysUnderTheFinger() {
        val zoomed = start.zoomBy(dragZoomFactor(-250f, height), focus.x, focus.y, width, height)

        val tapped = start.screenToGeo(focus.x, focus.y, width, height)
        val nowOnScreen = zoomed.geoToScreen(tapped.first, tapped.second, width, height)
        assertEquals(focus.x, nowOnScreen.x, 0.5f)
        assertEquals(focus.y, nowOnScreen.y, 0.5f)
    }
}
