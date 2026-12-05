package com.opensim.gateway.gateway

import com.opensim.gateway.core.common.ApiError
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

val JsonCodec: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

fun successEnvelope(data: JsonObject, meta: JsonObject? = null): JsonObject = buildJsonObject {
    put("success", true)
    put("data", data)
    if (meta != null) put("meta", meta)
}

fun successEnvelope(data: JsonArray, meta: JsonObject? = null): JsonObject = buildJsonObject {
    put("success", true)
    put("data", data)
    if (meta != null) put("meta", meta)
}

fun errorEnvelope(error: ApiError): JsonObject = buildJsonObject {
    put("success", false)
    putJsonObject("error") {
        put("code", error.code)
        put("message", error.message)
        if (error.details.isNotEmpty()) {
            putJsonObject("details") {
                error.details.forEach { (k, v) -> put(k, v) }
            }
        }
    }
}

fun pageMeta(limit: Int, offset: Int, total: Int?): JsonObject = buildJsonObject {
    put("limit", limit)
    put("offset", offset)
    if (total != null) put("total", total)
    put("has_more", total != null && offset + limit < total)
}

fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

fun JsonObject.obj(key: String): JsonObject? = runCatching { this[key]?.jsonObject }.getOrNull()
fun JsonObject.array(key: String): JsonArray? = runCatching { this[key]?.jsonArray }.getOrNull()

fun parseJsonObject(raw: String): JsonObject? = runCatching { JsonCodec.parseToJsonElement(raw).jsonObject }.getOrNull()

fun jsonObjectOf(vararg pairs: Pair<String, Any?>): JsonObject = buildJsonObject {
    pairs.forEach { (key, value) ->
        when (value) {
            null -> put(key, JsonPrimitive(null as String?))
            is String -> put(key, value)
            is Int -> put(key, value)
            is Long -> put(key, value)
            is Boolean -> put(key, value)
            is Double -> put(key, value)
            is JsonObject -> put(key, value)
            is JsonArray -> put(key, value)
            else -> put(key, value.toString())
        }
    }
}

fun jsonArrayOf(items: List<JsonObject>): JsonArray = JsonArray(items)

fun buildArray(block: kotlinx.serialization.json.JsonArrayBuilder.() -> Unit): JsonArray =
    kotlinx.serialization.json.buildJsonArray(block)
