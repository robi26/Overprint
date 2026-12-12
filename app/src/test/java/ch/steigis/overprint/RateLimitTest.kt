package ch.steigis.overprint

import ch.steigis.overprint.data.remote.garmin.rateLimitWaitSeconds
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class RateLimitTest {
    private val now = Instant.parse("2026-12-12T10:00:00Z")

    @Test
    fun withoutRetryAfterWaitsLongerEachTime() {
        assertEquals(60, rateLimitWaitSeconds(null, 1, now))
        assertEquals(120, rateLimitWaitSeconds("", 2, now))
        assertEquals(180, rateLimitWaitSeconds("soon", 3, now))
    }

    @Test
    fun retryAfterSecondsWins() {
        assertEquals(30, rateLimitWaitSeconds("30", 1, now))
        assertEquals(30, rateLimitWaitSeconds(" 30 ", 3, now))
    }

    @Test
    fun retryAfterDateIsCountedFromNow() {
        assertEquals(90, rateLimitWaitSeconds("Sat, 12 Dec 2026 10:01:30 GMT", 1, now))
    }

    @Test
    fun waitIsKeptBetweenFiveSecondsAndFiveMinutes() {
        assertEquals(5, rateLimitWaitSeconds("0", 1, now))
        assertEquals(5, rateLimitWaitSeconds("Sat, 12 Dec 2026 09:59:00 GMT", 1, now))
        assertEquals(300, rateLimitWaitSeconds("3600", 1, now))
    }
}
