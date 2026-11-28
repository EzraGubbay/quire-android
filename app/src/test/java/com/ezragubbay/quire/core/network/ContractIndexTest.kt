package com.ezragubbay.quire.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContractIndexTest {
    private val hex64 = Regex("^[0-9a-f]{64}$")

    @Test
    fun vendoredDirEqualsIndex() {
        val files = VendoredContract.vendoredNames.associateWith { VendoredContract.bytes(it) }
        assertEquals(emptyList<String>(), VendoredContract.problems(VendoredContract.indexFiles, files))
    }

    @Test
    fun contractShaIsShaOfIndex() {
        assertEquals(VendoredContract.sha256(VendoredContract.bytes("INDEX.json")) + "\n", VendoredContract.contractSha)
    }

    @Test
    fun indexShape() {
        assertEquals(listOf("contractVersion", "files", "generatedFrom"), VendoredContract.index.keys.toList())
        val version =
            (
                VendoredContract.index.getValue(
                    "contractVersion",
                ) as kotlinx.serialization.json.JsonPrimitive
            ).content
        assertTrue(version, Regex("^1\\.\\d+\\.\\d+$").matches(version))
        VendoredContract.indexFiles.forEach { (name, hash) -> assertTrue("bad hash for $name", hex64.matches(hash)) }
    }

    @Test
    fun contractSourceShape() {
        assertTrue(
            VendoredContract.contractSource,
            Regex("^EzraGubbay/quire@[0-9a-f]{40}\n$").matches(VendoredContract.contractSource),
        )
    }

    @Test
    fun checkerCatchesTamperingAndStrays() {
        val sha = VendoredContract.sha256("x".toByteArray())
        val problems =
            VendoredContract.problems(
                mapOf("a.json" to sha),
                mapOf("a.json" to "y".toByteArray(), "b.json" to "z".toByteArray()),
            )
        assertTrue(problems.toString(), "hash a.json" in problems && "extra b.json" in problems)
        assertEquals(listOf("missing a.json"), VendoredContract.problems(mapOf("a.json" to sha), emptyMap()))
    }
}
