package com.codeuncode.pith.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * Reads the fixtures the Mac version writes with `swift run CoreChecks --fixtures fixtures`.
 * The Kotlin core must give exactly the same answers.
 */
object Fixtures {
    private val folder: File by lazy {
        val path = System.getProperty("pith.fixtures") ?: error("pith.fixtures is not set; run the tests through Gradle")
        File(path).also { require(it.isDirectory) { "No fixtures at $it" } }
    }

    fun load(name: String): JsonObject = Json.parseToJsonElement(File(folder, name).readText()).jsonObject
}

val JsonElement.str: String get() = jsonPrimitive.content
val JsonElement.int: Int get() = jsonPrimitive.int
val JsonElement.bool: Boolean get() = jsonPrimitive.boolean
val JsonElement.arr: JsonArray get() = jsonArray
val JsonElement.obj: JsonObject get() = jsonObject
val JsonElement.isNull: Boolean get() = this is JsonNull
fun JsonElement.strOrNull(): String? = if (isNull) null else str
fun JsonElement.intOrNull(): Int? = if (isNull) null else int

fun hexToBytes(hex: String): ByteArray = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }

/** Collects mismatches so one run reports many, not just the first. */
class Mismatches(private val what: String, private val limit: Int = 25) {
    private val found = mutableListOf<String>()
    var checked = 0
        private set

    fun check(ok: Boolean, detail: () -> String) {
        checked++
        if (!ok) found += detail()
    }

    fun assertNone() {
        if (found.isNotEmpty()) {
            throw AssertionError("$what: ${found.size} of $checked differ from the Mac version\n" + found.take(limit).joinToString("\n"))
        }
        println("$what: all $checked match")
    }
}
