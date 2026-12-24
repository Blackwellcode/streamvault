package io.github.blackwellcode.streamvault.admin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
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
import java.util.concurrent.atomic.AtomicInteger

/** VOD management in AdminViewModel: paging, stepping back after an empty page, sent fields. */
@OptIn(ExperimentalCoroutinesApi::class)
class AdminViewModelVodTest {
    private lateinit var server: MockWebServer
    private lateinit var main: ExecutorService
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

    private fun vm(loader: VodLoader, changed: () -> Unit = {}) =
        AdminViewModel(AdminClient(server.url("/"), OkHttpClient.Builder().followRedirects(false).build()) { _, _ -> }, {}, loader, changed)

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
        vm.createUser("new", "secret-test", "", null) { cleared++ }
        waitFor("Error message") { vm.state.value.lastResult?.ok == false && vm.state.value.busyAction == null }
        assertEquals(0, cleared)
        vm.createUser("new", "secret-test", "", null) { cleared++ }
        waitFor("Success") { cleared == 1 }
    }

    @Test fun formsCloseOnlyAfterSuccess() {
        val fail = """{"success":false,"message":"already exists"}"""
        val ok = """{"success":true,"message":"ok"}"""
        val answers = java.util.concurrent.ConcurrentLinkedQueue(listOf(fail, ok, fail, ok, fail, ok))
        val inner = server.dispatcher
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.method == "POST" || request.method == "PUT") json(answers.remove()) else inner.dispatch(request)
        }
        val vm = vm(pages(1, { emptyList() }, CopyOnWriteArrayList()))
        val forms = listOf<(() -> Unit) -> Unit>(
            { done -> vm.renameVod(vod("a.mp4"), "b", done) },
            { done -> vm.saveVodInfo(vod("a.mp4"), "Title", "Text", done) },
            { done -> vm.updateUser("demo_user", true, null, "test-password", done) },
        )
        for (send in forms) {
            val closed = AtomicInteger()
            send { closed.incrementAndGet() }
            waitFor("Error message") { vm.state.value.lastResult?.ok == false && vm.state.value.busyAction == null }
            assertEquals(0, closed.get())
            send { closed.incrementAndGet() }
            waitFor("Success") { closed.get() == 1 && vm.state.value.busyAction == null }
        }
    }

    @Test fun loaderLoggedOutClearsState() {
        var loggedOut = false
        val vm = AdminViewModel(AdminClient(server.url("/"), OkHttpClient()) { _, _ -> }, { loggedOut = true }, { _, _ -> ApiResult.LoggedOut })
        vm.openVods("samplechannel")
        waitFor("Sign out") { loggedOut }
        assertEquals(null, vm.state.value.vodBrowser)
    }

    @Test fun infoWithoutDescriptionSendsOnlyTitleAndNotifiesSearch() {
        var changed = 0
        val vm = vm(pages(1, { listOf(vod("a.mp4")) }, CopyOnWriteArrayList()), { changed++ })
        vm.openVods("samplechannel")
        waitFor("List") { vm.state.value.vodBrowser?.loading == false }
        vm.saveVodInfo(vod("a.mp4"), "  New title ", null)
        waitFor("Response") { posts.size == 1 && vm.state.value.busyAction == null && changed == 1 }
        val p = posts.single()
        assertEquals("/vod/info/samplechannel/a.mp4", p.url.encodedPath)
        assertEquals("XMLHttpRequest", p.headers["X-Requested-With"])
        val body = p.body!!.utf8()
        assertTrue(body, body.contains("title=New%20title") || body.contains("title=New+title"))
        assertFalse(body, body.contains("description"))
        assertTrue(vm.state.value.lastResult!!.ok)
    }

    @Test fun infoWithDescriptionSendsIt() {
        val vm = vm(pages(1, { emptyList() }, CopyOnWriteArrayList()))
        vm.saveVodInfo(vod("a.mp4"), "T", "Text")
        waitFor("Response") { posts.size == 1 && vm.state.value.busyAction == null }
        assertTrue(posts.single().body!!.utf8().contains("description=Text"))
    }

    @Test fun renameRemuxAndDeleteHitTheirRoutes() {
        val vm = vm(pages(1, { emptyList() }, CopyOnWriteArrayList()))
        vm.renameVod(vod("a.mp4"), " b.mp4 ")
        waitFor("Rename") { posts.size == 1 && vm.state.value.busyAction == null }
        vm.remuxVod(vod("a.mp4"), reencodeAudio = true)
        waitFor("Remux") { posts.size == 2 && vm.state.value.busyAction == null }
        vm.deleteVod(vod("a.mp4"))
        waitFor("Delete") { posts.size == 3 && vm.state.value.busyAction == null }
        val (rename, remux, delete) = posts.toList()
        assertEquals("/vod/rename/samplechannel/a.mp4", rename.url.encodedPath)
        assertTrue(rename.body!!.utf8().contains("new_name=b.mp4"))
        assertEquals("/vod/remux/samplechannel/a.mp4", remux.url.encodedPath)
        assertTrue(remux.body!!.utf8().contains("reencode_audio=1"))
        assertEquals("/vod/delete/samplechannel/a.mp4", delete.url.encodedPath)
        assertEquals("XMLHttpRequest", delete.headers["X-Requested-With"])
    }
}
