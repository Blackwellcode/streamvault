package io.github.blackwellcode.streamvault

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.player.FakeSharedPreferences

/** An account is a name on one server; only a definite change may forget the watch data. */
class LastAccountTest {
    private val prefs = FakeSharedPreferences()
    private val account get() = LastAccount(prefs)
    private val home = "https://vault.example.com/".toHttpUrl()
    private val other = "https://other.example.com/".toHttpUrl()

    @Test fun sameAccountIsNoChange() {
        assertFalse("nothing known yet", account.switchTo(home, "Anna"))
        assertFalse(account.switchTo(home, " anna "))
        assertTrue(account.known)
    }

    @Test fun otherNameIsAChange() {
        account.switchTo(home, "anna")
        assertTrue(account.switchTo(home, "bert"))
        assertFalse(account.switchTo(home, "bert"))
    }

    @Test fun sameNameOnAnotherServerIsAChange() {
        account.switchTo(home, "anna")
        assertTrue(account.switchTo(other, "anna"))
        assertTrue(account.switchTo("http://other.example.com:8080/".toHttpUrl(), "anna"))
    }

    @Test fun restoredSessionFillsInTheAccountOnlyOnce() {
        account.rememberIfUnknown(home, "anna")
        account.rememberIfUnknown(home, "bert")
        assertFalse(account.switchTo(home, "anna"))
        assertTrue(account.switchTo(home, "bert"))
    }

    @Test fun withoutANameOnlyTheServerCounts() {
        account.rememberIfUnknown(home)
        assertEquals(false, account.known)
        assertTrue("another server is another account", LastAccount(prefs).switchTo(other, "anna"))
        prefs.values.clear()
        account.rememberIfUnknown(home)
        assertFalse("might be the same account", account.switchTo(home, "anna"))
    }
}
