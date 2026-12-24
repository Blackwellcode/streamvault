package io.github.blackwellcode.streamvault.data

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.Response

/**
 * Common evaluation of the live endpoints; [parse] receives the body of a 200 answer.
 * [refusals]: distinguish rejections with a specific error code immediately instead of continuing to wait.
 */
internal fun <T> Response.toLiveResult(refusals: Boolean = false, parse: (String) -> T): LiveResult<T> = when {
    isRedirect -> {
        val location = header("Location").orEmpty()
        val path = request.url.resolve(location)?.encodedPath ?: location
        if (path.startsWith("/login")) LiveResult.LoggedOut else LiveResult.Failed("Redirect to $path")
    }
    code == 200 -> LiveResult.Ok(parse(body.string()))
    code == 401 -> LiveResult.LoggedOut
    code == 404 -> LiveResult.NotFound
    refusals && (code == 403 || code == 429) -> when (TwitchParsing.errorCode(body.string())) {
        "forbidden" -> LiveResult.Forbidden
        "too_many_live" -> LiveResult.TooManyLive
        else -> LiveResult.Failed("HTTP $code")
    }
    else -> LiveResult.Failed("HTTP $code")
}

/**
 * Like `execute().use(block)`, but cancels the HTTP call as soon as the coroutine is cancelled
 * (otherwise a blocked call would keep running until timeout).
 */
internal suspend fun <R> Call.executeCancellable(block: (Response) -> R): R = coroutineScope {
    val call = this@executeCancellable
    val guard = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            call.cancel()
        }
    }
    try {
        call.execute().use(block)
    } finally {
        guard.cancel()
    }
}
