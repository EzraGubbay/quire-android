package com.ezragubbay.quire.core.network

import com.ezragubbay.quire.push.PushCategory
import com.ezragubbay.quire.push.PushPayloadParser
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Every vendored server fixture must decode into the DTO the app really uses, with unknown keys REJECTED, so a server
 * field the app has not modelled is caught here instead of being silently ignored. Production keeps
 * `ignoreUnknownKeys = true`; each fixture is also decoded with [QuireJson] to prove the compatibility guarantee.
 *
 * When the server adds a response field, add it to the DTO as nullable or defaulted. When it adds a fixture for an
 * endpoint the app does not call yet, list the file in [NOT_CONSUMED] with a reason.
 */
class ContractStrictDecodeTest {
    private val strict = Json(QuireJson) { ignoreUnknownKeys = false }

    private val wireCategories get() = PushCategory.entries.map { it.wire }

    private inline fun <reified T> decodeBoth(name: String): T {
        val text = VendoredContract.text(name)
        QuireJson.decodeFromString<T>(text)
        return strict.decodeFromString<T>(text)
    }

    private inline fun <reified T> exact(name: String): (String) -> Unit = { decodeBoth<T>(name) }

    private inline fun <reified T> request(name: String): (String) -> Unit =
        {
            val dto = decodeBoth<T>(name)
            assertEquals(
                Json.parseToJsonElement(VendoredContract.text(name)),
                Json.parseToJsonElement(QuireJson.encodeToString(dto)),
            )
        }

    private val exactChecks: Map<String, (String) -> Unit> by lazy {
        mapOf(
            "createThread.201.json" to exact<ThreadDto>("createThread.201.json"),
            "createThread.request.json" to request<CreateThreadRequest>("createThread.request.json"),
            "createUpload.202.auto.json" to exact<UploadJobDto>("createUpload.202.auto.json"),
            "createUpload.202.document.json" to exact<UploadJobDto>("createUpload.202.document.json"),
            "createUpload.202.note.json" to exact<UploadJobDto>("createUpload.202.note.json"),
            "getUpload.200.done.json" to exact<UploadJobDto>("getUpload.200.done.json"),
            "getUpload.200.note.json" to exact<UploadJobDto>("getUpload.200.note.json"),
            "createUpload.400.json" to errorCheck("createUpload.400.json", "invalid_request"),
            "createUpload.413.json" to errorCheck("createUpload.413.json", "invalid_request"),
            "getCourse.200.json" to exact<CourseDetailDto>("getCourse.200.json"),
            "getFile.200.json" to exact<CourseFileDto>("getFile.200.json"),
            "getMe.200.json" to exact<MeResponse>("getMe.200.json"),
            "getNote.200.json" to exact<NoteDetailDto>("getNote.200.json"),
            "getPushRegistration.200.json" to pushRegistration("getPushRegistration.200.json"),
            "putPushRegistration.200.json" to pushRegistration("putPushRegistration.200.json"),
            "listCourses.200.json" to exact<List<CourseSummaryDto>>("listCourses.200.json"),
            "listFiles.200.json" to exact<List<CourseFileDto>>("listFiles.200.json"),
            "listMessages.200.json" to exact<List<ChatMessageDto>>("listMessages.200.json"),
            "listNotes.200.json" to exact<List<NoteDto>>("listNotes.200.json"),
            "getOrCreateFileThread.200.json" to exact<ThreadDto>("getOrCreateFileThread.200.json"),
            "getOrCreateFileThread.201.json" to exact<ThreadDto>("getOrCreateFileThread.201.json"),
            "listRecentThreads.200.json" to exact<List<ThreadDto>>("listRecentThreads.200.json"),
            "listThreads.200.json" to exact<List<ThreadDto>>("listThreads.200.json"),
            "listSessions.200.json" to exact<List<CourseSessionDto>>("listSessions.200.json"),
            "pairDevice.200.json" to exact<PairResponse>("pairDevice.200.json"),
            "pairDevice.request.json" to request<PairRequest>("pairDevice.request.json"),
            "postMessage.request.json" to request<PostMessageRequest>("postMessage.request.json"),
            "putPushRegistration.request.json" to pushRegistrationRequest("putPushRegistration.request.json"),
            "sendTestPush.200.json" to exact<com.ezragubbay.quire.push.SendTestPushResponse>("sendTestPush.200.json"),
        )
    }

    private fun errorCheck(
        name: String,
        code: String,
    ): (String) -> Unit =
        {
            val env = decodeBoth<ErrorEnvelope>(name)
            assertEquals(code, env.error.code)
            if (code !in PENDING_ERROR_CODES) {
                assertTrue("$code is not an ErrorCode", ErrorCode.fromWire(code) != ErrorCode.Unknown)
            }
        }

    private fun pushRegistration(name: String): (String) -> Unit =
        {
            val dto = decodeBoth<com.ezragubbay.quire.push.PushRegistrationResponse>(name)
            val categories = dto.registration?.categories.orEmpty()
            assertTrue("unknown categories $categories", categories.all { it in wireCategories })
        }

    private fun pushRegistrationRequest(name: String): (String) -> Unit =
        {
            request<com.ezragubbay.quire.push.PushRegistrationRequest>(name)(name)
            val categories = decodeBoth<com.ezragubbay.quire.push.PushRegistrationRequest>(name).categories
            assertTrue("unknown categories $categories", categories.all { it in wireCategories })
        }

    private fun streamCheck(name: String): (String) -> Unit =
        {
            val lines = VendoredContract.text(name).lines().filter { it.isNotBlank() }
            assertTrue("empty stream", lines.isNotEmpty())
            lines.forEach { line -> streamLine(line) }
            val last =
                Json
                    .parseToJsonElement(lines.last())
                    .jsonObject
                    .getValue("type")
                    .jsonPrimitive.content
            assertTrue("stream must end with done or error, ended with $last", last == "done" || last == "error")
        }

    private fun streamLine(line: String) {
        val obj = Json.parseToJsonElement(line).jsonObject
        val type = obj.getValue("type").jsonPrimitive.content
        val allowed = checkNotNull(STREAM_KEYS[type]) { "unknown stream event type $type" }
        assertTrue("$type has unknown keys ${obj.keys - allowed}", allowed.containsAll(obj.keys))
        if (type != "error") obj["message"]?.let { strict.decodeFromJsonElement(ChatMessageDto.serializer(), it) }
        assertNotNull("parseChatLine rejected $type line", parseChatLine(line))
        if (type == "error") {
            val code = obj.getValue("code").jsonPrimitive.content
            assertTrue(
                "$code is not an ErrorCode",
                code in PENDING_ERROR_CODES || ErrorCode.fromWire(code) != ErrorCode.Unknown,
            )
        }
    }

    private fun pushCheck(name: String): (String) -> Unit =
        {
            val map =
                strict.decodeFromString(
                    MapSerializer(String.serializer(), String.serializer()),
                    VendoredContract.text(name),
                )
            assertNotNull("PushPayloadParser rejected $name", PushPayloadParser.parse(map))
            val allowed = checkNotNull(PUSH_KEYS[map["type"]]) { "unknown push type ${map["type"]}" }
            assertTrue("$name has unmodelled keys ${map.keys - allowed}", allowed.containsAll(map.keys))
        }

    private fun checkFor(name: String): ((String) -> Unit)? =
        exactChecks[name]
            ?: when {
                name.startsWith("error.") && name.endsWith(".json") ->
                    errorCheck(name, name.removePrefix("error.").removeSuffix(".json"))
                name.endsWith(".ndjson") -> streamCheck(name)
                name.startsWith("push.") && name.endsWith(".json") -> pushCheck(name)
                else -> null
            }

    @Test
    fun everyIndexFileHasACheck() {
        val uncovered = VendoredContract.indexFiles.keys.filter { checkFor(it) == null && it !in NOT_CONSUMED }
        assertEquals(
            "add a row to exactChecks (or NOT_CONSUMED with a reason) for: $uncovered",
            emptyList<String>(),
            uncovered,
        )
    }

    @Test
    fun noStaleTableRows() {
        val names = VendoredContract.indexFiles.keys
        assertTrue("stale exactChecks rows: ${exactChecks.keys - names}", names.containsAll(exactChecks.keys))
        assertTrue("stale NOT_CONSUMED rows: ${NOT_CONSUMED.keys - names}", names.containsAll(NOT_CONSUMED.keys))
        assertEquals(emptySet<String>(), exactChecks.keys intersect NOT_CONSUMED.keys)
    }

    @Test
    fun everyFixtureDecodesStrictlyAndInProduction() {
        val failures =
            VendoredContract.indexFiles.keys.mapNotNull { name ->
                val check = checkFor(name) ?: return@mapNotNull null
                try {
                    check(name)
                    null
                } catch (e: Exception) {
                    "$name: ${e.message}"
                } catch (e: AssertionError) {
                    "$name: ${e.message}"
                }
            }
        assertEquals(
            "The server added a field: add it to the DTO (nullable or defaulted), or list the file in NOT_CONSUMED.",
            emptyList<String>(),
            failures,
        )
    }

    @Test
    fun pushUnavailableIsModelled() {
        assertEquals(ErrorCode.PushUnavailable, ErrorCode.fromWire("push_unavailable"))
    }

    @Test
    fun pendingErrorCodesAreStillUnknown() {
        PENDING_ERROR_CODES.forEach { code ->
            assertTrue("error.$code.json missing from INDEX", "error.$code.json" in VendoredContract.indexFiles)
            assertEquals(
                "$code is modelled now: remove it from PENDING_ERROR_CODES",
                ErrorCode.Unknown,
                ErrorCode.fromWire(code),
            )
        }
    }

    @Test
    fun replayFixtureIsStoredUserThenDone() {
        fun events(name: String) =
            VendoredContract
                .text(name)
                .lines()
                .filter { it.isNotBlank() }
                .map { checkNotNull(parseChatLine(it)) }
        val replay = events("postMessage.200.replay.ndjson")
        val live = events("postMessage.200.normal.ndjson")
        assertEquals(listOf("User", "Done"), replay.map { it::class.simpleName })
        // A replay is the stored rows of the live turn: same message ids, no deltas, no failure.
        assertEquals((live.first() as ChatEvent.User).message.id, (replay[0] as ChatEvent.User).message.id)
        assertEquals((live.last() as ChatEvent.Done).message.id, (replay[1] as ChatEvent.Done).message.id)
        assertEquals(null, (replay[1] as ChatEvent.Done).message.failure)
    }

    @Test
    fun strictModeRejectsUnknownKeys() {
        val withExtra =
            (
                Json.parseToJsonElement(
                    VendoredContract.text("createThread.201.json"),
                ) as JsonObject
            ).toMutableMap()
        withExtra["surpriseField"] = Json.parseToJsonElement("1")
        val text = Json.encodeToString(JsonObject.serializer(), JsonObject(withExtra))
        QuireJson.decodeFromString<ThreadDto>(text)
        try {
            strict.decodeFromString<ThreadDto>(text)
            fail("strict decoding accepted an unknown key")
        } catch (_: SerializationException) {
            // expected
        }
    }

    private companion object {
        /**
         * Server error codes the app does not model yet (none today). A new server code goes here until ErrorCode
         * gains it; the test below fails once it does.
         */
        val PENDING_ERROR_CODES = emptySet<String>()

        /** Server fixtures for endpoints the app does not call yet (file name to reason). */
        val NOT_CONSUMED: Map<String, String> =
            listOf("getChanges.200.page.json", "getChanges.200.reset.json")
                .associateWith { "GET /changes is not called yet; change-feed sync is #195" }

        val STREAM_KEYS =
            mapOf(
                "user" to setOf("type", "message"),
                "delta" to setOf("type", "text"),
                "done" to setOf("type", "message"),
                "error" to setOf("type", "code", "message", "kind", "retryable"),
            )

        val PUSH_KEYS =
            mapOf(
                "files.added" to setOf("v", "type", "eventId", "course", "courseId", "fileId", "count"),
                "homework.due" to
                    setOf("v", "type", "eventId", "course", "courseId", "assignmentId", "number", "dueAt", "fileId"),
                "note.synthesized" to setOf("v", "type", "eventId", "course", "courseId", "noteId", "outcome"),
                "push.test" to setOf("v", "type", "eventId"),
            )
    }
}
