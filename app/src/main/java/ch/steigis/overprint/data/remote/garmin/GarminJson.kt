package ch.steigis.overprint.data.remote.garmin

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Lenient JSON reading shared by the Garmin health and training parsers. */
internal val json = Json { ignoreUnknownKeys = true }

internal fun String.jsonObjectOrNull(): JsonObject? =
    runCatching { json.parseToJsonElement(this) }.getOrNull() as? JsonObject

internal fun String.jsonElements(vararg keys: String): List<JsonElement> {
    val root = runCatching { json.parseToJsonElement(this) }.getOrNull() ?: return emptyList()
    return when (root) {
        is JsonArray -> root
        is JsonObject -> {
            keys.firstNotNullOfOrNull { key -> (root[key] as? JsonArray) }
                ?: (root["values"] as? JsonArray)
                ?: emptyList()
        }
        else -> emptyList()
    }
}

internal fun JsonObject.obj(vararg keys: String): JsonObject? =
    keys.firstNotNullOfOrNull { (this[it] as? JsonObject) }

internal fun JsonObject.str(key: String): String? =
    runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()?.takeIf { it.isNotBlank() && it != "null" }

internal fun JsonObject.date(): String? =
    str("calendarDate") ?: str("date") ?: str("day")

internal fun JsonObject.num(vararg keys: String): Double? {
    keys.forEach { key ->
        val el = this[key] ?: return@forEach
        when (el) {
            is JsonPrimitive -> {
                el.doubleOrNull?.takeIf { it.isFinite() }?.let { return it }
                el.contentOrNull?.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { return it }
            }
            is JsonObject -> el.num("value", "avg", "average")?.let { return it }
            else -> Unit
        }
    }
    return null
}
