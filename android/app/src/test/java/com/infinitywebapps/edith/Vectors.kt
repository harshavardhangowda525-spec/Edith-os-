package com.infinitywebapps.edith

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Loads shared vectors from protocol/ (added as test resources in app/build.gradle.kts). */
object Vectors {
    fun load(name: String): JsonObject {
        val text = Vectors::class.java.classLoader!!.getResourceAsStream(name)!!.readBytes().toString(Charsets.UTF_8)
        return Json.parseToJsonElement(text) as JsonObject
    }

    fun hex(s: String): ByteArray = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
