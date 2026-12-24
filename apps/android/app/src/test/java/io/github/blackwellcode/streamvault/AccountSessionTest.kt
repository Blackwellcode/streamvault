package io.github.blackwellcode.streamvault

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.blackwellcode.streamvault.data.LoginResult
import io.github.blackwellcode.streamvault.player.FakeSharedPreferences
import kotlin.coroutines.EmptyCoroutineContext

/** Sign-in and sign-out in the order the app relies on. */
@OptIn(ExperimentalCoroutinesApi::class)
class AccountSessionTest {
    private val prefs = FakeSharedPreferences()
    private val last = LastAccount(prefs)
    private val home = "https://vault.example.com/".toHttpUrl()
    private val other = "https://other.example.com/".toHttpUrl()
    private val log = mutableListOf<String>()
    private var answer: LoginResult = LoginResult.Success
    private var signOutDone: CompletableDeferred<Unit>? = null
    private var duringSignIn: () -> Unit = {}

    private fun TestScope.session() = AccountSession(
        scope = this,
        lastAccount = last,
        useServer = { log += "server ${it.host}" },
        signIn = { name, _ -> duringSignIn(); log += "in $name"; answer },
        signOut = { signOutDone?.await(); log += "out" },
        clearImages = { log += "images" },
        forgetWatchData = { log += "forget" },
        io = EmptyCoroutineContext,
    )

    private fun TestScope.login(session: AccountSession, name: String, server: HttpUrl = home): List<String> {
        log.clear()
        session.login(server, name, "pw") { log += if (it == answer) "result" else "wrong result" }
        runCurrent()
        return log.toList()
    }

    @Test fun anotherAccountForgetsBeforeAnythingIsLoaded() = runTest {
        last.switchTo(home, "anna")
        assertEquals(listOf("server vault.example.com", "in bert", "forget", "result"), login(session(), " bert "))
        assertEquals(listOf("server other.example.com", "in bert", "forget", "result"), login(session(), "bert", other))
    }

    @Test fun sameAccountKeepsItsData() = runTest {
        last.switchTo(home, "anna")
        assertEquals(listOf("server vault.example.com", "in Anna", "result"), login(session(), "Anna"))
        answer = LoginResult.TermsRequired
        assertEquals(listOf("server vault.example.com", "in anna", "result"), login(session(), "anna"))
    }

    /** Signed out in a version that neither deleted the positions nor remembered the account. */
    @Test fun unknownPreviousOwnerCountsAsAnotherAccount() = runTest {
        assertEquals(listOf("server vault.example.com", "in bert", "forget", "result"), login(session(), "bert"))
        assertEquals("known from now on", listOf("server vault.example.com", "in bert", "result"), login(session(), "bert"))
    }

    /** The session of the older version had already expired: only its server is known. */
    @Test fun knownServerWithoutANameCountsAsAnotherAccount() = runTest {
        last.rememberIfUnknown(home)
        assertEquals(listOf("server vault.example.com", "in bert", "forget", "result"), login(session(), "bert"))
    }

    @Test fun nameStoredByABackgroundRequestDuringSignInDoesNotHideTheUnknownOwner() = runTest {
        last.rememberIfUnknown(home)
        duringSignIn = { last.rememberIfUnknown(home, "bert") }
        assertEquals(listOf("server vault.example.com", "in bert", "forget", "result"), login(session(), "bert"))
    }

    @Test fun failedSignInChangesNothing() = runTest {
        last.switchTo(home, "anna")
        answer = LoginResult.WrongCredentials
        assertEquals(listOf("server vault.example.com", "in bert", "result"), login(session(), "bert"))
        answer = LoginResult.Success
        assertEquals(listOf("server vault.example.com", "in anna", "result"), login(session(), "anna"))
    }

    @Test fun signInWaitsForARunningSignOut() = runTest {
        last.switchTo(home, "anna")
        val session = session()
        signOutDone = CompletableDeferred()
        session.logout()
        runCurrent()
        assertEquals("the old session is still being closed", emptyList<String>(), login(session, "anna", other))
        signOutDone?.complete(Unit)
        runCurrent()
        assertEquals(listOf("out", "forget", "images", "server other.example.com", "in anna", "forget", "result"), log)
    }

    @Test fun signOutForgetsTheData() = runTest {
        session().logout()
        runCurrent()
        assertEquals(listOf("out", "forget", "images"), log)
    }
}
