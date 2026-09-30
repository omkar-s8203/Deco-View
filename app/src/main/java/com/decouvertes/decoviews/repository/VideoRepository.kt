package com.decouvertes.decoviews.repository

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class VideoRepository @Inject constructor() {
    private val _isStreaming = MutableStateFlow(false)
    val isStreaming: StateFlow<Boolean> = _isStreaming.asStateFlow()

    private val _currentResolution = MutableStateFlow("Disconnected")
    val currentResolution: StateFlow<String> = _currentResolution.asStateFlow()

    fun updateStreamingState(isStreaming: Boolean) {
        _isStreaming.value = isStreaming
    }

    fun updateResolution(width: Int, height: Int) {
        _currentResolution.value = "${width}x${height}"
    }
}