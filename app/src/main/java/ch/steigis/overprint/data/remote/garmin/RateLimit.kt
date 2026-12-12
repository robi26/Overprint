package ch.steigis.overprint.data.remote.garmin

import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * How a long health task answers Garmin's HTTP 429: wait, then ask again, up to [maxWaits]
 * times for one request. [onWait] is told before each wait, so the progress line can say so.
 */
class RateLimitBackoff(
    val maxWaits: Int = RATE_LIMIT_MAX_WAITS,
    val onWait: (seconds: Int, attempt: Int, maxWaits: Int) -> Unit = { _, _, _ -> },
)

const val RATE_LIMIT_MAX_WAITS = 3

/** Pause before each day's curves in long health tasks: about 10 requests a day. */
const val HEALTH_DAY_PAUSE_MILLIS = 500L

/**
 * Seconds to wait after a 429. Garmin's `Retry-After` (seconds or an HTTP date) wins when
 * present; otherwise one minute, then two, then three. Kept between 5 s and 5 min.
 */
fun rateLimitWaitSeconds(retryAfter: String?, attempt: Int, now: Instant = Instant.now()): Int {
    val header = retryAfter?.trim().orEmpty()
    val fromHeader = header.toLongOrNull() ?: runCatching {
        Duration.between(now, ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME)).seconds
    }.getOrNull()
    val seconds = fromHeader ?: (60L * attempt.coerceAtLeast(1))
    return seconds.coerceIn(5L, 300L).toInt()
}
