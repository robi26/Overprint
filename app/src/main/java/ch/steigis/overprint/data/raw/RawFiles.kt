package ch.steigis.overprint.data.raw

import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** The kinds of original activity file Overprint keeps. */
enum class RawFormat(val extension: String) {
    FIT("fit"),
    GPX("gpx"),
    TCX("tcx"),
    ;

    companion object {
        fun fromExtension(ext: String): RawFormat? = entries.firstOrNull { it.extension == ext.lowercase() }
    }
}

/** The SHA-256 of [bytes] as lowercase hex: the same file has the same hash, whatever its name. */
fun sha256Hex(bytes: ByteArray): String =
    java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** An activity's original file as downloaded or imported. */
class RawFile(val format: RawFormat, val bytes: ByteArray)

/**
 * What kind of file [bytes] is: the ".FIT" signature wins, then the XML root, then the file name.
 * Null when none of them says.
 */
fun rawFormatOf(bytes: ByteArray, fileName: String? = null): RawFormat? {
    if (bytes.size >= 12 && bytes.copyOfRange(8, 12).toString(Charsets.US_ASCII) == ".FIT") return RawFormat.FIT
    val head = bytes.copyOfRange(0, minOf(bytes.size, 512)).toString(Charsets.UTF_8)
    if (head.contains("<gpx")) return RawFormat.GPX
    if (head.contains("<TrainingCenterDatabase")) return RawFormat.TCX
    return fileName?.substringAfterLast('.', "")?.let { RawFormat.fromExtension(it) }
}

/**
 * The original files of activities, one per activity, gzipped in [dir] as `<activityId>.<ext>.gz`.
 * The app reads them back to parse an activity again without asking Garmin; the plain copies for
 * a shared folder are written elsewhere (see [mirrorFileName]).
 */
class RawFileStore(private val dir: File) {

    fun has(activityId: String): Boolean = format(activityId) != null

    /** The format [activityId]'s file is stored in, or null when none is stored. */
    fun format(activityId: String): RawFormat? = RawFormat.entries.firstOrNull { fileFor(activityId, it).isFile }

    fun ids(): Set<String> = dir.listFiles().orEmpty().mapNotNullTo(HashSet()) { storedId(it.name) }

    fun read(activityId: String): RawFile? {
        for (format in RawFormat.entries) {
            val file = fileFor(activityId, format)
            if (!file.isFile) continue
            return RawFile(format, GZIPInputStream(file.inputStream().buffered()).use { it.readBytes() })
        }
        return null
    }

    /** Stores [bytes] for [activityId], replacing whatever was stored for it, in any format. */
    fun write(activityId: String, format: RawFormat, bytes: ByteArray) {
        dir.mkdirs()
        val target = fileFor(activityId, format)
        val temp = File(dir, "${target.name}.tmp")
        GZIPOutputStream(temp.outputStream().buffered()).use { it.write(bytes) }
        if (!temp.renameTo(target)) {
            target.delete()
            if (!temp.renameTo(target)) {
                temp.delete()
                error("Could not store the original file of $activityId")
            }
        }
        RawFormat.entries.filter { it != format }.forEach { fileFor(activityId, it).delete() }
    }

    fun delete(activityId: String) {
        RawFormat.entries.forEach { fileFor(activityId, it).delete() }
    }

    private fun fileFor(activityId: String, format: RawFormat) =
        File(dir, "${safeName(activityId)}.${format.extension}.gz")

    private fun storedId(name: String): String? {
        if (!name.endsWith(".gz")) return null
        val base = name.removeSuffix(".gz")
        val ext = base.substringAfterLast('.', "")
        if (RawFormat.fromExtension(ext) == null) return null
        return decodeId(base.substringBeforeLast('.'))
    }
}

/**
 * An activity id as a file name. Ids are `garmin-<n>`, `file-<hash>-<size>` or `demo-…` and pass
 * unchanged; any other character becomes `%XX` (UTF-8), so [decodeId] gets the id back exactly.
 */
private fun safeName(activityId: String): String = buildString {
    activityId.toByteArray(Charsets.UTF_8).forEach { b ->
        val c = (b.toInt() and 0xFF).toChar()
        if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '.' || c == '_' || c == '-') append(c)
        else append('%').append("%02X".format(b.toInt() and 0xFF))
    }
}

private fun decodeId(name: String): String {
    if ('%' !in name) return name
    val out = java.io.ByteArrayOutputStream()
    var i = 0
    while (i < name.length) {
        val c = name[i]
        val hex = if (c == '%' && i + 2 < name.length) name.substring(i + 1, i + 3).toIntOrNull(16) else null
        if (hex != null) {
            out.write(hex)
            i += 3
        } else {
            out.write(c.code)
            i++
        }
    }
    return out.toString(Charsets.UTF_8.name())
}

/**
 * The plain file's name in the shared folder: `<yyyy-MM-dd>_<activityId>.<ext>`, so the folder
 * sorts by date and [activityIdFromMirrorName] can tell which activity a file belongs to.
 */
fun mirrorFileName(
    activityId: String,
    startTimeMillis: Long,
    format: RawFormat,
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val date = Instant.ofEpochMilli(startTimeMillis).atZone(zone).toLocalDate()
    return "${date}_${safeName(activityId)}.${format.extension}"
}

private val MIRROR_NAME =
    Regex("""^\d{4}-\d{2}-\d{2}_((?:[A-Za-z0-9._-]|%[0-9A-F]{2})+)\.(fit|gpx|tcx)$""", RegexOption.IGNORE_CASE)

/** The activity id in a name written by [mirrorFileName], or null for any other file. */
fun activityIdFromMirrorName(name: String): String? = MIRROR_NAME.matchEntire(name)?.groupValues?.get(1)?.let(::decodeId)

/** The Garmin activity id in an Overprint activity id such as `garmin-123`, or null. */
fun garminExternalId(activityId: String): String? =
    activityId.removePrefix("garmin-").takeIf { activityId.startsWith("garmin-") && it.isNotEmpty() }
