package io.github.blackwellcode.streamvault.desktop.system

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class SingleInstanceTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun secondStartSignalsFirstAndGetsNoLock() {
        val dir = tmp.newFolder("data")
        val first = SingleInstance.acquire(dir)
        assertNotNull(first)
        val shown = CountDownLatch(1)
        first!!.listen { shown.countDown() }
        try {
            assertNull(SingleInstance.acquire(dir))
            assertTrue("First instance did not receive show", shown.await(5, TimeUnit.SECONDS))
        } finally {
            first.close()
        }
    }

    @Test
    fun silentClientDoesNotBlockLaterShow() {
        val dir = tmp.newFolder("data")
        val first = SingleInstance.acquire(dir)!!
        val shown = CountDownLatch(1)
        first.listen { shown.countDown() }
        val port = java.io.File(dir, "instance.port").readText().trim().toInt()
        java.net.Socket(java.net.InetAddress.getLoopbackAddress(), port).use { _ ->
            try {
                assertNull(SingleInstance.acquire(dir))
                assertTrue("show hung behind a silent client", shown.await(5, TimeUnit.SECONDS))
            } finally {
                first.close()
            }
        }
    }

    @Test
    fun closeRemovesPortFile() {
        val dir = tmp.newFolder("data")
        SingleInstance.acquire(dir)!!.close()
        org.junit.Assert.assertFalse(java.io.File(dir, "instance.port").exists())
    }

    @Test
    fun unusableLockFileStillStartsAndLeavesPortFileAlone() {
        val dir = tmp.newFolder("data")
        java.io.File(dir, "instance.lock").mkdir() // Folder instead of file: opening fails
        val port = java.io.File(dir, "instance.port").apply { writeText("4711") }
        val instance = SingleInstance.acquire(dir)
        assertNotNull(instance)
        instance!!.listen { }
        instance.close()
        assertTrue(port.exists())
    }

    @Test
    fun lockIsFreeAgainAfterClose() {
        val dir = tmp.newFolder("data")
        SingleInstance.acquire(dir)!!.close()
        val again = SingleInstance.acquire(dir)
        assertNotNull(again)
        again!!.close()
    }

    @Test
    fun secondStartWithLiveMessageOpensLiveNotShow() {
        val dir = tmp.newFolder("data")
        val first = SingleInstance.acquire(dir)!!
        val shown = CountDownLatch(1)
        val live = CountDownLatch(1)
        val seenLogin = java.util.concurrent.atomic.AtomicReference<String>()
        first.listen(onShow = { shown.countDown() }, onOpenLive = { login ->
            seenLogin.set(login)
            live.countDown()
        })
        try {
            assertNull(SingleInstance.acquire(dir, SingleInstance.openLiveMessage("kilnmoth")))
            assertTrue("live did not arrive", live.await(5, TimeUnit.SECONDS))
            org.junit.Assert.assertEquals("kilnmoth", seenLogin.get())
            Thread.sleep(100)
            org.junit.Assert.assertEquals("show must not be triggered", 1L, shown.count)
        } finally {
            first.close()
        }
    }

    @Test
    fun invalidRawMessagesTriggerNoCallbackAndLaterShowStillWorks() {
        val dir = tmp.newFolder("data")
        val first = SingleInstance.acquire(dir)!!
        val shown = CountDownLatch(1)
        val lives = java.util.concurrent.atomic.AtomicInteger()
        first.listen(onShow = { shown.countDown() }, onOpenLive = { lives.incrementAndGet() })
        try {
            val port = java.io.File(dir, "instance.port").readText().trim().toInt()
            for (raw in listOf("live a-b\n", "hello\n")) {
                java.net.Socket(java.net.InetAddress.getLoopbackAddress(), port).use { socket ->
                    socket.getOutputStream().write(raw.toByteArray(Charsets.US_ASCII))
                }
            }
            assertNull(SingleInstance.acquire(dir))
            assertTrue("show after invalid messages did not arrive", shown.await(5, TimeUnit.SECONDS))
            Thread.sleep(200)
            org.junit.Assert.assertEquals("invalid message triggered live", 0, lives.get())
        } finally {
            first.close()
        }
    }

    /** Clicking a link while the first instance is still starting: the port file is still missing. */
    @Test
    fun secondStartWaitsUntilFirstInstanceHasPublishedItsPort() {
        val dir = tmp.newFolder("data")
        val first = SingleInstance.acquire(dir)!!
        val live = CountDownLatch(1)
        first.listen(onOpenLive = { live.countDown() }) { }
        val portFile = java.io.File(dir, "instance.port")
        val port = portFile.readText()
        assertTrue(portFile.delete())
        val publisher = Thread {
            Thread.sleep(500)
            portFile.writeText(port)
        }.apply { start() }
        try {
            assertNull(SingleInstance.acquire(dir, SingleInstance.openLiveMessage("kilnmoth")))
            assertTrue("Link was lost while the first instance was starting", live.await(5, TimeUnit.SECONDS))
        } finally {
            publisher.join()
            first.close()
        }
    }

    /** Port of a crashed run: nobody is listening there, the real one appears shortly after. */
    @Test
    fun secondStartRetriesWhenPortFileIsStale() {
        val dir = tmp.newFolder("data")
        val first = SingleInstance.acquire(dir)!!
        val live = CountDownLatch(1)
        first.listen(onOpenLive = { live.countDown() }) { }
        val portFile = java.io.File(dir, "instance.port")
        val port = portFile.readText()
        val deadPort = java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { it.localPort }
        portFile.writeText(deadPort.toString())
        val publisher = Thread {
            Thread.sleep(500)
            portFile.writeText(port)
        }.apply { start() }
        try {
            assertNull(SingleInstance.acquire(dir, SingleInstance.openLiveMessage("kilnmoth")))
            assertTrue("Link was lost to the stale port", live.await(5, TimeUnit.SECONDS))
        } finally {
            publisher.join()
            first.close()
        }
    }

    /** The read timeout applies to the whole message, not per byte. */
    @Test
    fun drippingClientDoesNotBlockLaterShow() {
        val dir = tmp.newFolder("data")
        val first = SingleInstance.acquire(dir)!!
        val shown = CountDownLatch(1)
        first.listen { shown.countDown() }
        val port = java.io.File(dir, "instance.port").readText().trim().toInt()
        val socket = java.net.Socket(java.net.InetAddress.getLoopbackAddress(), port)
        val dripper = Thread {
            try {
                repeat(40) {
                    socket.getOutputStream().write('x'.code)
                    Thread.sleep(300)
                }
            } catch (e: java.io.IOException) {
                // Expected: the instance disconnects the trickling client.
            }
        }.apply { isDaemon = true; start() }
        try {
            assertNull(SingleInstance.acquire(dir))
            assertTrue("show hung behind a trickling client", shown.await(5, TimeUnit.SECONDS))
        } finally {
            socket.close()
            dripper.join(2_000)
            first.close()
        }
    }

    @Test
    fun parseMessageAcceptsShowAndValidLive() {
        org.junit.Assert.assertEquals(SingleInstance.Companion.Message.Show, SingleInstance.parseMessage("show"))
        org.junit.Assert.assertEquals(
            SingleInstance.Companion.Message.OpenLive("abc"),
            SingleInstance.parseMessage("live abc"),
        )
    }

    @Test
    fun parseMessageRejectsInvalidLines() {
        assertNull(SingleInstance.parseMessage("live "))
        assertNull(SingleInstance.parseMessage("live ABC"))
        assertNull(SingleInstance.parseMessage("live " + "a".repeat(26)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun openLiveMessageRejectsInvalidLogin() {
        SingleInstance.openLiveMessage("a-b")
    }
}
