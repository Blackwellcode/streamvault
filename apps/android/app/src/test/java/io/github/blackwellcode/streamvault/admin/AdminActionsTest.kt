package io.github.blackwellcode.streamvault.admin

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import io.github.blackwellcode.streamvault.data.Vod
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Every server action of the admin area: request, refusal by the server, expired session, double tap. */
@OptIn(ExperimentalCoroutinesApi::class)
class AdminActionsTest {
    private class Case(val name: String, val method: String, val path: String, val fields: Map<String, String>, val start: AdminViewModel.() -> Unit)

    private val vod = Vod("demo_channel", "a b.mp4", "Title", "", 60, 1, null, "", "", "")
    private val clip = ClipSettings(20, 5, "F9", "high", true)

    private val forms = listOf(
        Case("Channel recorded", "POST", "/channels/add", mapOf("channel" to "alpha", "archive_name" to "archive", "mode" to "record")) { addChannel(" alpha ", " archive ", record = true) },
        Case("Channel live only", "POST", "/channels/add", mapOf("channel" to "alpha", "archive_name" to "", "mode" to "live_only")) { addChannel("alpha", "", record = false) },
        Case("Remove source", "POST", "/channels/remove/alpha", emptyMap()) { removeSource("alpha") },
        Case("Restart", "POST", "/channels/restart", emptyMap()) { restartRecorder() },
        Case("Recording on", "POST", "/channels/source_record/alpha", mapOf("enabled" to "1")) { setSourceRecord("alpha", true) },
        Case("Recording off", "POST", "/channels/source_record/alpha", mapOf("enabled" to "0")) { setSourceRecord("alpha", false) },
        Case("Start live", "POST", "/live/control/start/alpha", emptyMap()) { liveStart("alpha") },
        Case("Stop live", "POST", "/live/control/stop/alpha", emptyMap()) { liveStop("alpha") },
        Case("Admins only", "POST", "/streamer/archive/visibility", mapOf("visibility" to "admin")) { setVisibility("archive", adminOnly = true) },
        Case("Members", "POST", "/streamer/archive/visibility", mapOf("visibility" to "members")) { setVisibility("archive", adminOnly = false) },
        Case("Reset banner", "POST", "/streamer/archive/banner/update", mapOf("action" to "reset")) { resetBanner("archive") },
        Case("Clips with audio", "POST", "/admin/clip-settings", mapOf("preroll_sec" to "20", "postroll_sec" to "5", "quality" to "high", "hotkey" to "F9", "include_audio" to "1")) { saveClipSettings(clip) },
        Case("Clips without audio", "POST", "/admin/clip-settings", mapOf("preroll_sec" to "20", "postroll_sec" to "5", "quality" to "high", "hotkey" to "F9")) { saveClipSettings(clip.copy(includeAudio = false)) },
        Case("Create backup", "POST", "/admin/backups/create", emptyMap()) { createBackup() },
        Case("Delete backup", "POST", "/admin/backups/delete/streamvault_1.tar.gz", emptyMap()) { deleteBackup("streamvault_1.tar.gz") },
        Case("Remux all", "POST", "/admin/remux_all", emptyMap()) { remuxAll() },
        Case("Remux VOD", "POST", "/vod/remux/demo_channel/a%20b.mp4", emptyMap()) { remuxVod(vod) },
        Case("Description", "POST", "/vod/info/demo_channel/a%20b.mp4", mapOf("description" to "New & good")) { saveVodDescription(vod, " New & good ") },
    )
    private val jsons = listOf(
        Case("Create user", "POST", "/api/admin/users", mapOf("username" to "beta", "password" to "test-1234", "email" to "", "active" to "true", "group_id" to "7")) { createUser(" beta ", "test-1234", "", 7) },
        Case("User without group", "POST", "/api/admin/users", mapOf("username" to "beta", "password" to "test-1234", "email" to "b@example.com", "active" to "true")) { createUser("beta", "test-1234", "b@example.com", null) },
        Case("Group", "PUT", "/api/admin/users/beta", mapOf("group_id" to "7")) { setUserGroup("beta", 7) },
        Case("Password", "PUT", "/api/admin/users/beta", mapOf("password" to "test-1234")) { setUserPassword("beta", "test-1234") },
        Case("Delete user", "DELETE", "/api/admin/users/beta", emptyMap()) { deleteUser("beta") },
    )
    private val image: suspend () -> ImageLoad = { ImageLoad.Ok("image.png", "image/png", byteArrayOf(80, 78, 71)) }
    private val uploads = listOf(
        Case("Banner", "POST", "/streamer/archive/banner/update", emptyMap()) { uploadBanner("archive", image) },
        Case("Profile picture", "POST", "/streamer/archive/avatar/update", emptyMap()) { uploadAvatar("archive", image) },
    )

    private lateinit var server: MockWebServer
    private lateinit var main: ExecutorService
    private val models = CopyOnWriteArrayList<AdminViewModel>()
    private val writes = CopyOnWriteArrayList<RecordedRequest>()
    @Volatile private var reply: () -> MockResponse = { answer(200, """{"ok":true,"msg":"Server says yes"}""") }

    @Before fun setUp() {
        main = Executors.newSingleThreadExecutor()
        Dispatchers.setMain(main.asCoroutineDispatcher())
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.method != "GET" -> { writes += request; reply() }
                request.url.encodedPath == "/api/app/channels" -> answer(200, """{"csrf_token":"t"}""")
                else -> answer(200, """{"ok":true,"csrf_token":"t"}""")
            }
        }
        server.start()
    }

    @After fun tearDown() {
        server.close()
        // A reload still running would otherwise report after resetMain and fail an unrelated test.
        runBlocking { withTimeout(10_000) { models.forEach { it.viewModelScope.coroutineContext.job.cancelAndJoin() } } }
        Dispatchers.resetMain()
        main.shutdownNow()
    }

    private fun answer(code: Int, body: String) = MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    private fun vm(http: OkHttpClient = OkHttpClient(), onLoggedOut: () -> Unit = {}) =
        AdminViewModel(AdminClient(server.url("/"), http.newBuilder().followRedirects(false).build()) { _, _ -> }, onLoggedOut).also { models += it }

    private fun waitFor(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "Timeout: $what" }
            Thread.sleep(5)
        }
    }

    private fun formFields(body: String) = body.split('&').associate {
        URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
    }

    private fun run(c: Case): RecordedRequest {
        writes.clear()
        val vm = vm()
        vm.(c.start)()
        waitFor(c.name) { vm.state.value.lastResult != null }
        assertEquals(c.name, ActionMessage(true, "Server says yes"), vm.state.value.lastResult)
        val sent = writes.single()
        assertEquals(c.name, c.method, sent.method)
        assertEquals(c.name, c.path, sent.url.encodedPath)
        assertEquals(c.name, "t", sent.headers["X-CSRFToken"])
        assertEquals(c.name, "1", sent.headers[AdminClient.APP_HEADER])
        return sent
    }

    @Test fun formActionsSendExactlyTheirFields() = forms.forEach { c ->
        assertEquals(c.name, c.fields + ("csrf_token" to "t"), formFields(run(c).body!!.utf8()))
    }

    @Test fun jsonActionsSendExactlyTheirFields() = jsons.forEach { c ->
        val o = JSONObject(run(c).body!!.utf8())
        assertEquals(c.name, c.fields + ("csrf_token" to "t"), o.keys().asSequence().associateWith { o.get(it).toString() })
    }

    @Test fun uploadsSendImageInTheFieldOfTheirRoute() {
        val banner = run(uploads[0]).body!!.utf8()
        assertTrue(banner, banner.contains("name=\"banner_file\"; filename=\"image.png\"") && banner.contains("name=\"action\"") && banner.contains("save"))
        assertTrue(banner, banner.contains("Content-Type: image/png") && banner.contains("PNG") && banner.contains("name=\"csrf_token\""))
        val avatar = run(uploads[1]).body!!.utf8()
        assertTrue(avatar, avatar.contains("name=\"avatar_file\"; filename=\"image.png\"") && avatar.contains("name=\"csrf_token\""))
        assertFalse(avatar, avatar.contains("name=\"action\""))
    }

    @Test fun refusalsShowTheServerText() {
        for (code in listOf(200, 400, 409)) {
            reply = { answer(code, """{"ok":false,"error":"Server says no"}""") }
            (forms + jsons + uploads).forEach { c ->
                val vm = vm()
                vm.(c.start)()
                waitFor("${c.name} $code") { vm.state.value.lastResult != null }
                val r = vm.state.value.lastResult!!
                assertFalse("${c.name} $code", r.ok)
                assertTrue("${c.name} $code: ${r.text}", r.text.endsWith("Server says no"))
            }
        }
    }

    @Test fun expiredSessionLogsOut() {
        reply = { answer(401, """{"error":"login_required"}""") }
        (forms + jsons + uploads).forEach { c ->
            var out = 0
            val vm = vm { out++ }
            vm.(c.start)()
            waitFor(c.name) { out == 1 }
            assertEquals(c.name, AdminUiState(), vm.state.value)
        }
    }

    @Test fun doubleTapSendsOneRequest() = (forms + jsons + uploads).forEach { c ->
        writes.clear()
        val vm = vm()
        vm.(c.start)()
        vm.(c.start)()
        waitFor(c.name) { vm.state.value.overview != null && !vm.state.value.loading }
        assertEquals(c.name, 1, writes.size)
    }

    @Test fun successCallbackRunsOnlyWhenTheServerAgrees() {
        var done = 0
        val starts = listOf<AdminViewModel.() -> Unit>(
            { addChannel("a", "", record = true) { done++ } },
            { createUser("a", "test-1234", "", null) { done++ } },
            { setUserPassword("a", "test-1234") { done++ } },
        )
        reply = { answer(400, """{"ok":false,"error":"no"}""") }
        starts.forEach { start -> vm().let { vm -> vm.start(); waitFor("Refusal") { vm.state.value.overview != null && !vm.state.value.loading } } }
        assertEquals(0, done)
        reply = { answer(200, """{"ok":true}""") }
        starts.forEach { start -> vm().let { vm -> vm.start(); waitFor("Approval") { vm.state.value.overview != null && !vm.state.value.loading } } }
        assertEquals(3, done)
    }

    @Test fun liveStartWithoutServerTextOnlyClaimsTheRequest() {
        reply = { answer(200, """{"ok":true,"msg":null,"error":null}""") }
        val vm = vm()
        vm.liveStart("alpha")
        waitFor("Response") { vm.state.value.lastResult != null }
        assertEquals("Live start for alpha requested.", vm.state.value.lastResult!!.text)
    }

    @Test fun unreadableImageSendsNothingAndLocksWhileLoading() {
        val gate = CompletableDeferred<ImageLoad>()
        val vm = vm()
        vm.uploadBanner("archive") { gate.await() }
        vm.restartRecorder()
        assertEquals("Upload banner", vm.state.value.busyAction)
        gate.complete(ImageLoad.Failed("Only JPG, PNG, WEBP or GIF."))
        waitFor("Message") { vm.state.value.lastResult != null }
        assertEquals(ActionMessage(false, "Upload banner: Only JPG, PNG, WEBP or GIF."), vm.state.value.lastResult)
        assertTrue(writes.isEmpty())
    }

    @Test fun restartAndBackupWaitLongerThanOtherCalls() {
        val short = OkHttpClient.Builder().readTimeout(200, TimeUnit.MILLISECONDS).build()
        reply = { Thread.sleep(600); answer(200, """{"ok":true,"msg":"finished"}""") }
        for (start in listOf<AdminViewModel.() -> Unit>({ restartRecorder() }, { createBackup() })) {
            val vm = vm(short)
            vm.start()
            waitFor("Response") { vm.state.value.lastResult != null }
            assertEquals(ActionMessage(true, "finished"), vm.state.value.lastResult)
        }
    }

    @Test fun passwordNeverReachesTheState() {
        val vm = vm()
        val seen = CopyOnWriteArrayList<String>()
        vm.createUser("beta", "secret-1234", "", null)
        while (vm.state.value.lastResult == null) seen += vm.state.value.toString()
        seen += vm.state.value.toString()
        assertTrue(seen.none { "secret-1234" in it })
    }

    @Test fun refreshLoadsGroups() {
        val inner = server.dispatcher
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.url.encodedPath == "/api/admin/groups") answer(200, """{"ok":true,"groups":[{"id":3,"name":"Friends","member_count":2}]}""") else inner.dispatch(request)
        }
        val vm = vm()
        vm.refresh()
        waitFor("Groups") { vm.state.value.groups.isNotEmpty() }
        assertEquals(listOf(AdminGroup(3, "Friends", "", 2)), vm.state.value.groups)
    }

    @Test fun lostRightsWhileLoadingClearEverythingShownBefore() {
        for (lost in listOf("/api/admin/users", "/api/admin/groups")) {
            var allowed = true
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when {
                    request.url.encodedPath == lost && !allowed -> answer(403, """{"error":"forbidden"}""")
                    request.url.encodedPath == "/api/admin/users" -> answer(200, """{"users":[{"username":"alpha"}]}""")
                    request.url.encodedPath == "/api/admin/groups" -> answer(200, """{"groups":[{"id":3,"name":"Friends"}]}""")
                    else -> answer(200, """{"csrf_token":"t","backups":[{"filename":"streamvault_1.tar.gz"}]}""")
                }
            }
            val vm = vm()
            vm.refresh()
            waitFor("Loaded $lost") { vm.state.value.groups.isNotEmpty() && vm.state.value.users.isNotEmpty() }
            allowed = false
            vm.refresh()
            waitFor("Refused $lost") { vm.state.value.error != null }
            assertEquals(lost, AdminUiState(error = "This account is not an admin."), vm.state.value)
        }
    }

    @Test fun libraryReloadsOnlyAfterSuccessfulArchiveChanges() {
        val visible = setOf("Channel recorded", "Channel live only", "Remove source", "Admins only", "Members", "Reset banner", "Banner", "Profile picture")
        for (success in listOf(true, false)) {
            reply = { answer(200, """{"ok":$success}""") }
            val reloaded = (forms + jsons + uploads).filter { c ->
                var calls = 0
                val vm = AdminViewModel(AdminClient(server.url("/"), OkHttpClient()) { _, _ -> }, {}, onArchivesChanged = { calls++ }).also { models += it }
                vm.(c.start)()
                waitFor(c.name) { vm.state.value.overview != null && !vm.state.value.loading }
                calls > 0
            }.map { it.name }.toSet()
            assertEquals(if (success) visible else emptySet<String>(), reloaded)
        }
    }
}
