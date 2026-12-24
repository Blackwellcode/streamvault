package io.github.blackwellcode.streamvault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.data.ApiResult

class ClipsViewModelTest {
    @Test fun reloadWithoutListReplacesErrorWithSpinner() {
        val withoutList = ClipsUiState(error = "No connection").refreshStarted()
        assertTrue(withoutList.refreshing)
        assertEquals(null, withoutList.error)
        val withList = ClipsUiState(clips = emptyList(), error = "No connection").refreshStarted()
        assertEquals("No connection", withList.error)
    }

    @Test fun loadErrorReturnsMessageForEveryApiResultCase() {
        assertEquals("", ClipsViewModel.loadError(ApiResult.Ok("Value")))
        assertEquals("Not signed in.", ClipsViewModel.loadError(ApiResult.LoggedOut))
        assertEquals(
            "Please accept the terms of service once in your browser on the /terms page of your server.",
            ClipsViewModel.loadError(ApiResult.TermsRequired),
        )
        assertEquals("Your account is not allowed to view clips.", ClipsViewModel.loadError(ApiResult.Forbidden))
        assertEquals(
            "The server does not support the clip list yet (update required).",
            ClipsViewModel.loadError(ApiResult.NotFound),
        )
        assertEquals("Too many requests. Please wait a moment.", ClipsViewModel.loadError(ApiResult.RateLimited))
        assertTrue(ClipsViewModel.loadError(ApiResult.ServerError(503)).contains("503"))
        assertEquals("No connection", ClipsViewModel.loadError(ApiResult.NetworkError("No connection")))
    }
}
