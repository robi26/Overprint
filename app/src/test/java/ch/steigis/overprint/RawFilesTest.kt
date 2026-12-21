package ch.steigis.overprint

import ch.steigis.overprint.data.backup.BackupSettings
import ch.steigis.overprint.data.parse.ActivityFileParser
import ch.steigis.overprint.data.prefs.AppSettings
import ch.steigis.overprint.data.raw.RawFileStore
import ch.steigis.overprint.data.raw.RawFormat
import ch.steigis.overprint.data.raw.activityIdFromMirrorName
import ch.steigis.overprint.data.raw.garminExternalId
import ch.steigis.overprint.data.raw.mirrorFileName
import ch.steigis.overprint.data.raw.rawFormatOf
import ch.steigis.overprint.ui.settings.originalFilesSummary
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.zip.GZIPInputStream

class RawFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    /** A FIT header (".FIT" at bytes 8-11) followed by repetitive data, like a real record stream. */
    private val fit = byteArrayOf(14, 0x10, 0, 0, 0, 0, 0, 0) + ".FIT".toByteArray() + ByteArray(4000) { (it % 7).toByte() }

    @Test fun storeKeepsBytesAndCompressesThem() {
        val store = RawFileStore(tmp.root)
        store.write("garmin-123", RawFormat.FIT, fit)

        val read = store.read("garmin-123")!!
        assertEquals(RawFormat.FIT, read.format)
        assertArrayEquals(fit, read.bytes)
        val onDisk = File(tmp.root, "garmin-123.fit.gz")
        assertTrue(onDisk.length() < fit.size)
        assertArrayEquals(fit, GZIPInputStream(onDisk.inputStream()).use { it.readBytes() })
        assertEquals(setOf("garmin-123"), store.ids())
        assertTrue(store.has("garmin-123"))
        assertFalse(store.has("garmin-124"))
    }

    @Test fun writingAnotherFormatReplacesTheOldFile() {
        val store = RawFileStore(tmp.root)
        store.write("file-1-2", RawFormat.GPX, "<gpx/>".toByteArray())
        store.write("file-1-2", RawFormat.FIT, fit)

        assertEquals(RawFormat.FIT, store.format("file-1-2"))
        assertEquals(listOf("file-1-2.fit.gz"), tmp.root.list()!!.toList())
    }

    @Test fun deleteRemovesTheFileAndIdsIgnoreStrayFiles() {
        val store = RawFileStore(tmp.root)
        store.write("garmin-1", RawFormat.FIT, fit)
        File(tmp.root, "garmin-2.fit.gz.tmp").writeText("half")
        File(tmp.root, "notes.txt").writeText("x")

        assertEquals(setOf("garmin-1"), store.ids())
        store.delete("garmin-1")
        assertNull(store.read("garmin-1"))
        assertEquals(emptySet<String>(), store.ids())
    }

    @Test fun negativeHashIdsSurviveTheRoundTrip() {
        val id = ActivityFileParser.idFor("Morning run.fit", fit)
        val store = RawFileStore(tmp.root)
        store.write(id, RawFormat.FIT, fit)
        assertEquals(setOf(id), store.ids())
        val name = mirrorFileName(id, 0L, RawFormat.FIT, ZoneId.of("UTC"))
        assertEquals(id, activityIdFromMirrorName(name))
    }

    @Test fun unusualIdsComeBackExactly() {
        val id = "file-Zürich lauf/1:2%"
        val store = RawFileStore(tmp.root)
        store.write(id, RawFormat.FIT, fit)
        assertEquals(setOf(id), store.ids())
        assertArrayEquals(fit, store.read(id)!!.bytes)
        val name = mirrorFileName(id, 0L, RawFormat.FIT, ZoneId.of("UTC"))
        assertTrue(name, name.matches(Regex("[A-Za-z0-9._%-]+")))
        assertEquals(id, activityIdFromMirrorName(name))
        // A % that is not an escape is not a name Overprint wrote.
        assertNull(activityIdFromMirrorName("2026-01-01_a%zz.fit"))
    }

    @Test fun formatComesFromContentBeforeName() {
        assertEquals(RawFormat.FIT, rawFormatOf(fit, "track.gpx"))
        assertEquals(RawFormat.GPX, rawFormatOf("<?xml version=\"1.0\"?><gpx version=\"1.1\">".toByteArray(), "a.bin"))
        assertEquals(RawFormat.TCX, rawFormatOf("<TrainingCenterDatabase>".toByteArray(), null))
        assertEquals(RawFormat.TCX, rawFormatOf("garbage".toByteArray(), "ride.TCX"))
        assertNull(rawFormatOf("garbage".toByteArray(), "notes.txt"))
    }

    @Test fun mirrorNameSortsByLocalDateAndNamesTheActivity() {
        val zone = ZoneId.of("Europe/Zurich")
        // 00:30 in Zürich on 21 December is still 20 December in UTC: the local date names it.
        val start = LocalDateTime.of(2026, 12, 21, 0, 30).atZone(zone).toInstant().toEpochMilli()
        val name = mirrorFileName("garmin-987654", start, RawFormat.FIT, zone)

        assertEquals("2026-12-21_garmin-987654.fit", name)
        assertEquals("garmin-987654", activityIdFromMirrorName(name))
        assertEquals("garmin-987654", activityIdFromMirrorName("2026-12-20_garmin-987654.FIT"))
    }

    @Test fun otherFileNamesAreNotTakenForActivities() {
        assertNull(activityIdFromMirrorName("garmin-987654.fit"))
        assertNull(activityIdFromMirrorName("2026-12-20_garmin-987654.fit.part"))
        assertNull(activityIdFromMirrorName("2026-12-20 Morning run.fit"))
        assertNull(activityIdFromMirrorName("2026-12-20_x.zip"))
    }

    @Test fun garminIdOnlyFromGarminActivities() {
        assertEquals("123", garminExternalId("garmin-123"))
        assertNull(garminExternalId("file-1-2"))
        assertNull(garminExternalId("garmin-"))
    }

    @Test fun idBySizeMatchesIdByBytes() {
        assertEquals(ActivityFileParser.idFor("a.fit", fit), ActivityFileParser.idFor("a.fit", fit.size.toLong()))
    }

    @Test fun folderIsNeverPartOfABackup() {
        val settings = AppSettings(rawFolderUri = "content://tree/primary%3ASync")
        val restored = BackupSettings.from(settings).applyTo(AppSettings(rawFolderUri = "content://tree/other"))
        assertEquals("content://tree/other", restored.rawFolderUri)
    }

    @Test fun summaryLine() {
        assertEquals("No original activity file is stored yet.", originalFilesSummary(0, 0))
        assertEquals(
            "Overprint keeps the original files of 12 activities. 3 Garmin activities have none yet.",
            originalFilesSummary(12, 3),
        )
        assertEquals("Overprint keeps the original file of 1 activity. 1 Garmin activity has none yet.", originalFilesSummary(1, 1))
    }
}
