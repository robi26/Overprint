package ch.steigis.overprint

import ch.steigis.overprint.data.remote.garmin.GarminClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Test

class GarminCancelTest {
    @Test
    fun aCancelledClientFailsAtOnceWithoutAskingGarmin() {
        val client = GarminClient()
        client.cancel()
        // The request is refused before it is sent, so this needs no network.
        assertThrows(CancellationException::class.java) {
            runBlocking { client.requestHealthChartReload("2026-12-01") }
        }
    }
}
