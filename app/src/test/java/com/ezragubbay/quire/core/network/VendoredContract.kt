package com.ezragubbay.quire.core.network

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.security.MessageDigest

/** Test-only view of the vendored server contract: `contract/mobile-v1/` plus `CONTRACT_SHA` and `CONTRACT_SOURCE`. */
internal object VendoredContract {
    private const val INDEX = "INDEX.json"

    val dir: File by lazy {
        val url =
            checkNotNull(VendoredContract::class.java.getResource("/contract/mobile-v1")) { "missing contract dir" }
        require(url.protocol == "file") { "contract dir must be a plain directory, was ${url.protocol}" }
        File(url.toURI())
    }

    fun bytes(name: String): ByteArray = File(dir, name).readBytes()

    fun text(name: String): String = bytes(name).toString(Charsets.UTF_8)

    fun sha256(data: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(data).joinToString("") {
            "%02x".format(it)
        }

    val index: JsonObject by lazy { Json.parseToJsonElement(text(INDEX)).jsonObject }

    val indexFiles: Map<String, String> by lazy {
        index.getValue("files").jsonObject.mapValues { it.value.jsonPrimitive.content }
    }

    val vendoredNames: List<String> by lazy {
        dir
            .list()
            .orEmpty()
            .filter { it != INDEX }
            .sorted()
    }

    val contractSha: String by lazy { resourceText("/contract/CONTRACT_SHA") }

    val contractSource: String by lazy { resourceText("/contract/CONTRACT_SOURCE") }

    private fun resourceText(path: String): String =
        checkNotNull(VendoredContract::class.java.getResourceAsStream(path)) { "missing $path" }
            .use { it.readBytes().toString(Charsets.UTF_8) }

    /** Pure check of a set of files against an INDEX `files` map. Empty means they agree. */
    fun problems(
        indexFiles: Map<String, String>,
        files: Map<String, ByteArray>,
    ): List<String> =
        buildList {
            indexFiles.keys
                .filter { it !in files }
                .sorted()
                .forEach { add("missing $it") }
            files.keys
                .filter { it !in indexFiles }
                .sorted()
                .forEach { add("extra $it") }
            indexFiles.forEach { (name, want) ->
                val data = files[name]
                if (data != null && sha256(data) != want) add("hash $name")
            }
        }
}
