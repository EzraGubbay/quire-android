package com.ezragubbay.quire

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Runs the real `scripts/check-release.sh` against fake `gh`, `apkanalyzer` and `apksigner` tools, with the same
 * cases as [ReleaseChecksTest]. The script and the Kotlin rules are separate implementations; this test is what
 * fails when they drift apart.
 */
class CheckReleaseScriptTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var releases: File
    private lateinit var bin: File
    private lateinit var calls: File
    private val tags = mutableListOf<String>()

    private class Run(
        val exit: Int,
        val out: String,
        val err: String,
    )

    @Before
    fun setUp() {
        assumeTrue(File("/bin/bash").exists())
        releases = tmp.newFolder("releases")
        bin = tmp.newFolder("bin")
        calls = tmp.newFile("calls.log")
        tool(
            "gh",
            """
            R="${'$'}FAKE_RELEASES"
            case "${'$'}1 ${'$'}2" in
              "release view")
                [ -d "${'$'}R/${'$'}3/assets" ] || exit 1
                ls "${'$'}R/${'$'}3/assets"
                ;;
              "release download")
                tag="${'$'}3"
                shift 3
                dir=""
                while [ ${'$'}# -gt 0 ]; do
                  case "${'$'}1" in --dir) dir="${'$'}2"; shift 2 ;; *) shift ;; esac
                done
                for f in "${'$'}R/${'$'}tag/assets/"*.apk; do
                  if [ -e "${'$'}f" ]; then cp "${'$'}f" "${'$'}dir/"; fi
                done
                exit 0
                ;;
              "release list") cat "${'$'}R/tags.txt" ;;
              *) exit 1 ;;
            esac
            """,
        )
        tool(
            "apkanalyzer",
            """
            echo "apkanalyzer ${'$'}*" >> "${'$'}FAKE_CALLS"
            [ -f "${'$'}3" ] || exit 1
            if grep -q '^broken${'$'}' "${'$'}3"; then exit 1; fi
            case "${'$'}2" in
              application-id) k=id ;;
              version-name) k=name ;;
              version-code) k=code ;;
              *) exit 1 ;;
            esac
            sed -n "s/^${'$'}k=//p" "${'$'}3"
            """,
        )
        tool(
            "apksigner",
            """
            echo "apksigner ${'$'}*" >> "${'$'}FAKE_CALLS"
            [ -f "${'$'}3" ] || exit 1
            echo "Signer #1 certificate SHA-256 digest: ${'$'}(sed -n 's/^cert=//p' "${'$'}3")"
            """,
        )
    }

    private fun tool(
        name: String,
        body: String,
    ) {
        File(bin, name).apply {
            writeText("#!/bin/sh\n" + body.trimIndent() + "\n")
            setExecutable(true)
        }
    }

    /** A fake published release; [apks] are the `.apk` asset names, each carrying the same manifest. */
    private fun release(
        tag: String,
        name: String,
        code: Int,
        cert: String = "aa",
        apks: List<String> = listOf("quire-$tag.apk"),
    ) {
        val assets = File(releases, "$tag/assets").apply { mkdirs() }
        apks.forEach { File(assets, it).writeText("id=$APP_ID\nname=$name\ncode=$code\ncert=$cert\n") }
        tags += tag
        File(releases, "tags.txt").writeText(tags.joinToString("\n") + "\n")
    }

    private fun script(): File {
        val start = System.getProperty("user.dir").orEmpty()
        var dir: File? = File(start).absoluteFile
        while (dir != null) {
            File(dir, "scripts/check-release.sh").takeIf { it.isFile }?.let { return it }
            dir = dir.parentFile
        }
        error("scripts/check-release.sh not found above $start")
    }

    private fun check(tag: String): Run {
        val out = tmp.newFile()
        val err = tmp.newFile()
        val builder =
            ProcessBuilder("/bin/bash", script().path, tag, "owner/repo")
                .redirectOutput(out)
                .redirectError(err)
        builder.environment().apply {
            put("PATH", bin.path + File.pathSeparator + System.getenv("PATH"))
            put("FAKE_RELEASES", releases.path)
            put("FAKE_CALLS", calls.path)
            remove("EXPECTED_CERT_SHA256")
        }
        val process = builder.start()
        assertTrue("check-release.sh timed out", process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS))
        return Run(process.exitValue(), out.readText(), err.readText())
    }

    private fun passingPair() {
        release("v1.1.0", "1.1.0", code = 2)
        release("v1.0.0", "1.0.0", code = 1)
    }

    @Test
    fun aCompatibleRelease_passes() {
        passingPair()

        val run = check("v1.1.0")

        assertEquals(run.err, 0, run.exit)
        assertTrue(run.out, "PASS" in run.out)
    }

    @Test
    fun twoApkAssets_fail() {
        release("v1.1.0", "1.1.0", code = 2, apks = listOf("a.apk", "b.apk"))

        val run = check("v1.1.0")

        assertEquals(1, run.exit)
        assertTrue(run.err, "found 2" in run.err)
    }

    @Test
    fun aVersionNameThatDiffersFromTheTag_fails() {
        release("v1.1.0", "1.1.1", code = 2)

        assertEquals(1, check("v1.1.0").exit)
    }

    @Test
    fun aTagWithoutV_fails() {
        release("1.1.0", "1.1.0", code = 2)

        assertEquals(1, check("1.1.0").exit)
    }

    @Test
    fun aVersionCodeThatDoesNotIncrease_fails() {
        release("v1.1.0", "1.1.0", code = 1)
        release("v1.0.0", "1.0.0", code = 1)

        assertEquals(1, check("v1.1.0").exit)
    }

    @Test
    fun aDifferentSigningCertificate_fails() {
        release("v1.1.0", "1.1.0", code = 2, cert = "aa")
        release("v1.0.0", "1.0.0", code = 1, cert = "bb")

        val run = check("v1.1.0")

        assertEquals(1, run.exit)
        assertTrue(run.err, "certificate differs" in run.err)
    }

    @Test
    fun aMissingRelease_failsAsNotFound_notAsZeroApks() {
        val run = check("v9.9.9")

        assertEquals(1, run.exit)
        assertTrue(run.err, "not found" in run.err)
        assertTrue(run.err, "found 0" !in run.err)
    }

    @Test
    fun aPreviousReleaseWithoutAnApk_isSkipped_andNoToolRunsOnAnEmptyPath() {
        release("v1.1.0", "1.1.0", code = 3)
        release("v1.0.5", "1.0.5", code = 2, apks = listOf("notes.txt"))
        File(releases, "v1.0.5/assets/notes.txt").writeText("not an apk\n")
        release("v1.0.0", "1.0.0", code = 1)

        val run = check("v1.1.0")

        assertEquals(run.err, 0, run.exit)
        assertTrue(run.out, "skip v1.0.5" in run.out)
        val logged = calls.readLines().filter { it.isNotBlank() }
        assertTrue("the SDK tools ran", logged.isNotEmpty())
        assertTrue(logged.toString(), logged.all { it.endsWith(".apk") })
    }

    @Test
    fun aPreviousReleaseWhoseApkCannotBeRead_fails() {
        release("v1.1.0", "1.1.0", code = 3)
        release("v1.0.5", "1.0.5", code = 2)
        File(releases, "v1.0.5/assets/quire-v1.0.5.apk").appendText("broken\n")
        release("v1.0.0", "1.0.0", code = 1)

        val run = check("v1.1.0")

        assertEquals(1, run.exit)
        assertTrue(run.err, "could not read the APK of v1.0.5" in run.err)
        assertTrue(run.out, "skip v1.0.5" !in run.out)
    }

    @Test
    fun aDifferentCertificateIsReported_evenWhenTheVersionCodeIsUnreadable() {
        release("v1.1.0", "1.1.0", code = 3, cert = "aa")
        release("v1.0.0", "1.0.0", code = 1, cert = "bb")
        File(releases, "v1.0.0/assets/quire-v1.0.0.apk")
            .writeText("id=$APP_ID\nname=1.0.0\ncode=abc\ncert=bb\n")

        val run = check("v1.1.0")

        assertEquals(1, run.exit)
        assertTrue(run.err, "certificate differs" in run.err)
        assertTrue(run.out, "skip v1.0.0 (bad versionCode)" in run.out)
    }

    private companion object {
        const val TIMEOUT_SECONDS = 30L
        const val APP_ID = "com.ezragubbay.quire"
    }
}
