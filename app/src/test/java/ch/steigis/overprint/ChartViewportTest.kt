package ch.steigis.overprint

import ch.steigis.overprint.ui.components.ChartViewport
import ch.steigis.overprint.ui.components.formatRange
import ch.steigis.overprint.ui.components.minSpanFor
import ch.steigis.overprint.ui.components.visibleIndexLabels
import ch.steigis.overprint.ui.components.zoomWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartViewportTest {
    private val width = 1000f

    @Test
    fun zoomingKeepsThePointUnderTheFingerInPlace() {
        val (start, end) = zoomWindow(0f, 1f, focusPx = 300f, widthPx = width, panPx = 0f, zoom = 2f)
        assertEquals(0.5f, end - start, 1e-6f)
        // 30% across the plot was 0.3 of the range before, and still is after.
        assertEquals(0.3f, start + (end - start) * 0.3f, 1e-6f)
    }

    @Test
    fun theWindowStaysInsideTheRangeAndNoNarrowerThanMinSpan() {
        listOf(0f, 500f, 1000f).forEach { focus ->
            val (start, end) = zoomWindow(0f, 1f, focus, width, panPx = 0f, zoom = 1000f, minSpan = 0.05f)
            assertTrue(start >= 0f && end <= 1f)
            assertEquals(0.05f, end - start, 1e-5f)
        }
        val (start, end) = zoomWindow(0.9f, 1f, 500f, width, panPx = -5000f, zoom = 1f, minSpan = 0.05f)
        assertEquals(1f, end, 1e-6f)
        assertEquals(0.9f, start, 1e-6f)
    }

    @Test
    fun panningDoesNothingAtTheFullRange() {
        assertEquals(0f to 1f, zoomWindow(0f, 1f, 500f, width, panPx = 50f, zoom = 1f))
    }

    @Test
    fun panningMovesTheWindowAgainstTheDrag() {
        val (start, end) = zoomWindow(0.4f, 0.6f, 500f, width, panPx = 100f, zoom = 1f)
        // Dragging right by a tenth of the plot shows what was a tenth of the window to the left.
        assertEquals(0.38f, start, 1e-6f)
        assertEquals(0.58f, end, 1e-6f)
    }

    @Test
    fun zoomingOutReturnsToTheFullRange() {
        var window = zoomWindow(0f, 1f, 800f, width, 0f, zoom = 4f)
        assertEquals(0.25f, window.second - window.first, 1e-6f)
        window = zoomWindow(window.first, window.second, 800f, width, 0f, zoom = 1f / 8f)
        assertEquals(0f to 1f, window)
    }

    @Test
    fun minSpanShowsAboutThreePoints() {
        assertEquals(1f, minSpanFor(3), 0f)
        assertEquals(0.3f, minSpanFor(10), 1e-6f)
        assertEquals(0.03f, minSpanFor(100), 1e-6f)
        assertEquals(0.01f, minSpanFor(100_000), 0f)
    }

    @Test
    fun screenAndRangePositionsRoundTrip() {
        val viewport = ChartViewport(minSpan = 0.05f)
        viewport.transform(focusPx = 250f, widthPx = width, panPx = 0f, zoom = 4f)
        listOf(0f, 123f, 500f, 999f).forEach { px ->
            val fraction = viewport.fractionAt(px, width)
            assertEquals(px, viewport.xOf(fraction.toDouble(), width), 1e-2f)
            assertTrue(viewport.shows(fraction.toDouble()))
        }
        assertFalse(viewport.shows(viewport.end + 0.01))
    }

    @Test
    fun zoomInStopsAtMinSpanAndResetRestoresTheRange() {
        val viewport = ChartViewport(minSpan = 0.1f)
        assertTrue(viewport.canZoomIn)
        repeat(20) { viewport.transform(500f, width, 0f, 1.5f) }
        assertFalse(viewport.canZoomIn)
        assertTrue(viewport.zoomed)
        viewport.reset()
        assertFalse(viewport.zoomed)
        assertEquals(1f, viewport.span, 0f)
    }

    @Test
    fun aSharedUnitIsWrittenOnce() {
        assertEquals("58–72 bpm", formatRange("58 bpm", "72 bpm"))
        assertEquals("42–58 ms", formatRange("42 ms", "58 ms"))
        assertEquals("7h 02m–8h 02m", formatRange("7h 02m", "8h 02m"))
        assertEquals("4:10–5:00", formatRange("4:10", "5:00"))
        assertEquals("3 km–4 mi", formatRange("3 km", "4 mi"))
    }

    @Test
    fun onlyLabelsInTheWindowAreShownAtTheirPlace() {
        val labels = (1..10).map { "W$it" }
        val viewport = ChartViewport(minSpan = 0.05f)
        val all = visibleIndexLabels(labels, viewport, centered = true)
        assertEquals("W1", all.first().second)
        assertEquals(0.05f, all.first().first, 1e-6f)
        // Zoomed to the right half: the left half's labels drop out, the rest spread over the plot.
        viewport.transform(focusPx = 1000f, widthPx = 1000f, panPx = 0f, zoom = 2f)
        val right = visibleIndexLabels(labels, viewport, centered = true)
        assertTrue(right.all { (_, label) -> label.removePrefix("W").toInt() > 5 })
        assertTrue(right.all { (frac, _) -> frac in 0f..1f })
    }
}
