package io.github.blackwellcode.streamvault.admin

import androidx.lifecycle.viewModelScope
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import io.github.blackwellcode.streamvault.data.ApiResult
import io.github.blackwellcode.streamvault.data.Vod
import io.github.blackwellcode.streamvault.data.VodPage
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** VOD management in AdminViewModel: paging, stepping back after an empty page, sent fields. */
@OptIn(ExperimentalCoroutinesApi::class)
class AdminViewModelVodTest {
    private lateinit var server: MockWebServer
    private lateinit var main: ExecutorService
    private val models = CopyOnWriteArrayList<AdminViewModel>()
    private val posts = CopyOnWriteArrayList<RecordedRequest>()

    @Before fun setUp() {
        main = Executors.newSingleThreadExecutor()
        Dispatchers.setMain(main.asCoroutineDispatcher())
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.url.encodedPath == "/api/app/channels" -> json("""{"csrf_token":"t"}""")
                request.method == "POST" -> { posts += request; json("""{"success":true,"message":"ok"}""") }
                else -> MockResponse.Builder().code(404).build()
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

    private fun json(body: String) = MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body(body).build()

    private fun vod(name: String) = Vod("samplechannel", name, "Title $name", "Game", 60, 1, null, "", "", "")

    private fun waitFor(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "Timeout: $what" }
            Thread.sleep(10)
        }
    }

    private fun vm(loader: VodLoader, changed: (Vod?) -> Unit = {}) =
        AdminViewModel(AdminClient(server.url("/"), OkHttpClient.Builder().followRedirects(false).build()) { _, _ -> }, {}, loader, changed).also { models += it }

    private fun pages(total: Int, vodsOn: (Int) -> List<Vod>, seen: MutableList<Int>) = VodLoader { _, p ->
        seen += p
        ApiResult.Ok(VodPage(p, total, total * 10, vodsOn(p)))
    }

    @Test fun opensPagesAndIgnoresOutOfRange() {
        val seen = CopyOnWriteArrayList<Int>()
        val vm = vm(pages(2, { p -> listOf(vod("p$p.mp4")) }, seen))
        vm.openVods("samplechannel")
        waitFor("Page 1") { vm.state.value.vodBrowser?.loading == false }
        assertEquals(2, vm.state.value.vodBrowser!!.totalPages)
        vm.vodPage(3); vm.vodPage(0)
        vm.vodPage(2)
        waitFor("Page 2") { vm.state.value.vodBrowser?.let { !it.loading && it.page == 2 } == true }
        assertEquals(listOf(1, 2), seen.toList())
        assertEquals("p2.mp4", vm.state.value.vodBrowser!!.vods.single().name)
        vm.closeVods()
        assertEquals(null, vm.state.value.vodBrowser)
    }

    @Test fun emptyLastPageStepsBack() {
        val seen = CopyOnWriteArrayList<Int>()
        val vm = vm(pages(2, { p -> if (p == 2) emptyList() else listOf(vod("a.mp4")) }, seen))
        vm.openVods("samplechannel")
        waitFor("Page 1") { vm.state.value.vodBrowser?.loading == false }
        vm.vodPage(2)
        waitFor("Step back") { seen.size >= 3 && vm.state.value.vodBrowser?.loading == false }
        assertEquals(listOf(1, 2, 1), seen.toList())
        assertEquals(1, vm.state.value.vodBrowser!!.page)
        assertEquals("a.mp4", vm.state.value.vodBrowser!!.vods.single().name)
    }

    @Test fun formIsClearedOnlyAfterSuccess() {
        val answers = ArrayDeque(listOf("""{"success":false,"message":"already there"}""", """{"success":true,"message":"ok"}"""))
        val inner = server.dispatcher
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.method == "POST") json(answers.removeFirst()) else inner.dispatch(request)
        }
        var cleared = 0
        val vm = vm(pages(1, { emptyList() }, CopyOnWriteArrayList()))
        vm.banIp("203.0.113.9") { cleared++ }
        waitFor("Error message") { vm.state.value.lastResult?.ok == false && vm.state.value.busyAction == null }
        assertEquals(0, cleared)
        vm.banIp("203.0.113.9") { cleared++ }
        waitFor("Success") { cleared == 1 }
    }

    @Test fun loaderLoggedOutClearsState() {
        var loggedOut = false
        val vm = AdminViewModel(AdminClient(server.url("/"), OkHttpClient()) { _, _ -> }, { loggedOut = true }, { _, _ -> ApiResult.LoggedOut }).also { models += it }
        vm.openVods("samplechannel")
        waitFor("Sign out") { loggedOut }
        assertEquals(null, vm.state.value.vodBrowser)
    }

    @Test fun titleSendsOnlyTitleAndNotifiesSearch() {
        var changed = 0
        val vm = vm(pages(1, { listOf(vod("a.mp4")) }, CopyOnWriteArrayList()), { changed++ })
        vm.openVods("samplechannel")
        waitFor("List") { vm.state.value.vodBrowser?.loading == false }
        vm.saveVodTitle(vod("a.mp4"), "  New title ")
        waitFor("Response") { posts.size == 1 && vm.state.value.busyAction == null && changed == 1 }
        val p = posts.single()
        assertEquals("/vod/info/samplechannel/a.mp4", p.url.encodedPath)
        assertEquals("XMLHttpRequest", p.headers["X-Requested-With"])
        val body = p.body!!.utf8()
        assertTrue(body, body.contains("title=New%20title") || body.contains("title=New+title"))
        assertFalse(body, body.contains("description"))
        assertTrue(vm.state.value.lastResult!!.ok)
    }

    @Test fun renameAndDeleteHitTheirRoutes() {
        val gone = CopyOnWriteArrayList<String?>()
        val vm = vm(pages(1, { emptyList() }, CopyOnWriteArrayList()), { gone += it?.name })
        vm.renameVod(vod("a.mp4"), " b.mp4 ")
        waitFor("Rename") { posts.size == 1 && vm.state.value.busyAction == null }
        vm.deleteVod(vod("a.mp4"))
        waitFor("Delete") { posts.size == 2 && vm.state.value.busyAction == null }
        val (rename, delete) = posts.toList()
        assertEquals("/vod/rename/samplechannel/a.mp4", rename.url.encodedPath)
        assertTrue(rename.body!!.utf8().contains("new_name=b.mp4"))
        assertEquals("/vod/delete/samplechannel/a.mp4", delete.url.encodedPath)
        assertEquals("XMLHttpRequest", delete.headers["X-Requested-With"])
        waitFor("Directory") { gone.size == 2 }
        assertEquals(listOf<String?>("a.mp4", "a.mp4"), gone.toList())
    }

    @Test fun failedDeleteKeepsVodInIndex() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                json(if (request.method == "POST") """{"success":false,"message":"is being recorded"}""" else """{"csrf_token":"t"}""")
        }
        val gone = CopyOnWriteArrayList<String?>()
        val vm = vm(pages(1, { emptyList() }, CopyOnWriteArrayList()), { gone += it?.name })
        vm.deleteVod(vod("a.mp4"))
        waitFor("Message") { gone.size == 1 && vm.state.value.busyAction == null }
        assertEquals(listOf<String?>(null), gone.toList())
        assertEquals(ActionMessage(false, "is being recorded"), vm.state.value.lastResult)
    }

    @Test fun userSwitchKeepsGroup() {
        val vm = vm(pages(1, { emptyList() }, CopyOnWriteArrayList()))
        val puts = CopyOnWriteArrayList<RecordedRequest>()
        val inner = server.dispatcher
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.method == "PUT") { puts += request; json("""{"ok":true}""") } else inner.dispatch(request)
        }
        vm.setUserActive(AdminUser("anna", "", "viewer", true, 7, "Friends", false, 0, 0), active = false)
        waitFor("Response") { puts.size == 1 && vm.state.value.busyAction == null }
        assertEquals("/api/admin/users/anna", puts.single().url.encodedPath)
        val body = org.json.JSONObject(puts.single().body!!.utf8())
        assertFalse(body.getBoolean("active"))
        assertEquals(7L, body.getLong("group_id"))
        assertFalse(body.has("password"))
    }

    @Test fun editDialogClosesOnlyAfterSuccess() {
        val vm = vm(pages(1, { emptyList() }, CopyOnWriteArrayList()))
        val inner = server.dispatcher
        var closed = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse.Builder().code(500).build()
        }
        val edits = listOf<(() -> Unit) -> Unit>(
            { vm.renameVod(vod("a.mp4"), "b", it) },
            { vm.saveVodTitle(vod("a.mp4"), "New", it) },
            { vm.saveVodDescription(vod("a.mp4"), "New", it) },
        )
        for (edit in edits) {
            edit { closed++ }
            waitFor("Error") { vm.state.value.busyAction == null && vm.state.value.lastResult?.ok == false }
        }
        assertEquals(0, closed)
        server.dispatcher = inner
        edits.forEachIndexed { i, edit ->
            edit { closed++ }
            waitFor("Success $i") { closed == i + 1 && vm.state.value.busyAction == null }
        }
    }

    @Test fun renameKeepsDotsAndAddsExtensionOnce() {
        val vm = vm(pages(1, { emptyList() }, CopyOnWriteArrayList()))
        listOf("Raid 1.5 Finale" to "Raid 1.5 Finale.mp4", "b.MP4" to "b.MP4").forEachIndexed { i, (typed, sent) ->
            vm.renameVod(vod("a.mp4"), typed)
            waitFor("Rename $i") { posts.size == i + 1 && vm.state.value.busyAction == null }
            val body = posts[i].body!!.utf8()
            assertEquals(sent, java.net.URLDecoder.decode(body.substringAfter("new_name=").substringBefore('&'), "UTF-8"))
        }
    }

    @Test fun failedPageShowsNoVodsOfTheOldPage() {
        val vm = vm({ _, p -> if (p == 2) ApiResult.NetworkError("gone") else ApiResult.Ok(VodPage(1, 2, 20, listOf(vod("a.mp4")))) })
        vm.openVods("samplechannel")
        waitFor("Page 1") { vm.state.value.vodBrowser?.loading == false }
        vm.vodPage(2)
        waitFor("Error") { vm.state.value.vodBrowser?.error != null }
        val b = vm.state.value.vodBrowser!!
        assertEquals(2, b.page)
        assertEquals(2, b.totalPages)
        assertTrue(b.vods.isEmpty())
    }

    @Test fun lostAdminRightsClearLoadedData() {
        var allowed = true
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                !allowed -> MockResponse.Builder().code(403).body("""{"error":"forbidden"}""").build()
                request.url.encodedPath == "/api/admin/users" -> json("""{"users":[{"username":"anna","active":true,"group_id":2}]}""")
                else -> json("""{"ok":true,"csrf_token":"t","bans":["203.0.113.7"]}""")
            }
        }
        val vm = vm(pages(1, { listOf(vod("a.mp4")) }, CopyOnWriteArrayList()))
        vm.refresh(); vm.openVods("samplechannel")
        waitFor("Load") { vm.state.value.users.size == 1 && vm.state.value.vodBrowser?.loading == false }
        allowed = false
        vm.refresh()
        waitFor("Error") { vm.state.value.error != null }
        assertEquals(AdminUiState(error = "This account is not an admin."), vm.state.value)
    }

    @Test fun userSwitchSendsGroupFromLatestLoad() {
        val bodies = CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.method == "PUT" -> { bodies += request.body!!.utf8(); json("""{"ok":true}""") }
                request.url.encodedPath == "/api/admin/users" -> json("""{"users":[{"username":"anna","active":true,"group_id":5}]}""")
                else -> json("""{"ok":true,"csrf_token":"t"}""")
            }
        }
        val vm = vm(pages(1, { emptyList() }, CopyOnWriteArrayList()))
        vm.refresh()
        waitFor("Users") { vm.state.value.users.isNotEmpty() }
        vm.setUserActive(vm.state.value.users.single().copy(groupId = 2), active = false)
        waitFor("Response") { bodies.size == 1 }
        assertEquals(5, org.json.JSONObject(bodies.single()).getInt("group_id"))
    }

    @Test fun doubleTapWhileActionRunsSendsOnlyOneRequest() {
        val restartRequests = CopyOnWriteArrayList<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.url.encodedPath == "/api/app/channels") return json("""{"csrf_token":"t"}""")
                if (request.method == "POST") {
                    restartRequests += request
                    Thread.sleep(250)
                    return json("""{"ok":true}""")
                }
                return MockResponse.Builder().code(404).build()
            }
        }
        val vm = vm(pages(1, { emptyList() }, CopyOnWriteArrayList()))
        vm.restartRecorder()
        vm.restartRecorder()
        waitFor("Recorder action") { restartRequests.size == 1 && vm.state.value.busyAction == null }
        assertEquals("/channels/restart", restartRequests.single().url.encodedPath)
    }

    @Test fun clearingDuringRunningActionCancelsItAndDropsAdminState() {
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.url.encodedPath == "/api/app/channels") return json("""{"csrf_token":"t"}""")
                if (request.method == "POST") {
                    requests += request
                    Thread.sleep(500)
                    return json("""{"ok":true}""")
                }
                return MockResponse.Builder().code(404).build()
            }
        }
        val vm = vm(pages(1, { emptyList() }, CopyOnWriteArrayList()))
        vm.restartRecorder()
        waitFor("Request") { requests.isNotEmpty() }
        vm.clear()
        waitFor("Sign out") { vm.state.value == AdminUiState() }
        Thread.sleep(600)
        assertEquals(AdminUiState(), vm.state.value)
    }
}
