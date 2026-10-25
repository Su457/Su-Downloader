package com.su.downloader.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Transient requests must not survive dismissal, an inactive page, or a foreground transition. */
@Stable
internal class HistorySearchFocusState {
    var requestId by mutableIntStateOf(0)
        private set
    var pending by mutableStateOf(false)
        private set
    var focused by mutableStateOf(false)

    fun request(canSearch: Boolean) {
        if (!canSearch) return
        requestId += 1
        pending = true
    }

    fun dismiss() {
        pending = false
    }

    fun consume(id: Int, canSearch: Boolean): Boolean {
        if (!canSearch) {
            dismiss()
            return false
        }
        if (!pending || id != requestId) return false
        pending = false
        return true
    }
}
