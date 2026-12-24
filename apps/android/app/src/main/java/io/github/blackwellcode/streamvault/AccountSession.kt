package io.github.blackwellcode.streamvault

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import io.github.blackwellcode.streamvault.data.LoginResult
import kotlin.coroutines.CoroutineContext

/**
 * Order of sign-in and sign-out around the data that belongs to one account: another one must
 * neither see nor upload the playback positions stored on this device.
 */
internal class AccountSession(
    private val scope: CoroutineScope,
    private val lastAccount: LastAccount,
    private val useServer: (HttpUrl) -> Unit,
    private val signIn: suspend (username: String, password: String) -> LoginResult,
    private val signOut: suspend () -> Unit,
    private val clearImages: suspend () -> Unit,
    /** Runs on [io]. */
    private val forgetWatchData: () -> Unit,
    private val io: CoroutineContext = Dispatchers.IO,
) {
    private var loginJob: Job? = null
    private var logoutJob: Job? = null

    /** [onResult] runs after the data of a previous account is gone, so that nothing of it is loaded or uploaded. */
    fun login(server: HttpUrl, username: String, password: String, onResult: (LoginResult) -> Unit) {
        loginJob = scope.launch {
            // A sign-out still in progress belongs to the old server and would delete the new session's data.
            logoutJob?.join()
            // Before signing in: afterwards a background request may already have stored the new name.
            val ownerKnown = lastAccount.known
            useServer(server)
            val result = signIn(username.trim(), password)
            if (result == LoginResult.Success || result == LoginResult.TermsRequired) {
                val changed = lastAccount.switchTo(server, username)
                // Data of an unknown owner (older app version) may be somebody else's; the server still has the positions.
                if (changed || !ownerKnown) withContext(io) { forgetWatchData() }
            }
            onResult(result)
        }
    }

    fun logout() {
        loginJob?.cancel()
        logoutJob = scope.launch {
            signOut()
            withContext(io) { forgetWatchData() }
            clearImages()
        }
    }
}
