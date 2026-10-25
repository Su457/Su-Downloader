package com.su.downloader.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistorySearchFocusStateTest {
    @Test
    fun `pull request is consumed once and does not replay on resume`() {
        val state = HistorySearchFocusState()
        state.request(canSearch = true)
        assertTrue(state.consume(state.requestId, canSearch = true))
        assertFalse(state.consume(state.requestId, canSearch = true))
    }

    @Test
    fun `outside tap cancels a request while scroll animation is pending`() {
        val state = HistorySearchFocusState()
        state.request(canSearch = true)
        val request = state.requestId
        state.dismiss()
        assertFalse(state.consume(request, canSearch = true))
    }

    @Test
    fun `inactive history page cannot request the keyboard`() {
        val state = HistorySearchFocusState()
        state.request(canSearch = false)
        assertFalse(state.pending)
        assertFalse(state.consume(state.requestId, canSearch = true))
    }

    @Test
    fun `foreground loss cancels pending work even after returning`() {
        val state = HistorySearchFocusState()
        state.request(canSearch = true)
        assertFalse(state.consume(state.requestId, canSearch = false))
        assertFalse(state.consume(state.requestId, canSearch = true))
    }

    @Test
    fun `old scrolling request cannot consume a newer pull gesture`() {
        val state = HistorySearchFocusState()
        state.request(canSearch = true)
        val previous = state.requestId
        state.request(canSearch = true)
        assertFalse(state.consume(previous, canSearch = true))
        assertTrue(state.consume(state.requestId, canSearch = true))
    }
}
