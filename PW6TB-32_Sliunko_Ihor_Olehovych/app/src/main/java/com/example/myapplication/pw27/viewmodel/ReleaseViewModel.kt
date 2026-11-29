package com.example.myapplication.pw27.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.myapplication.pw27.release.BuildInfo
import com.example.myapplication.pw27.release.BuildInspector
import com.example.myapplication.pw27.release.ReadinessItem
import com.example.myapplication.pw27.release.SmokeResult
import com.example.myapplication.pw27.release.SmokeTestRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ReleaseUiState(
    val build: BuildInfo? = null,
    val readiness: List<ReadinessItem> = emptyList(),
    val running: Boolean = false,
    val results: List<SmokeResult> = emptyList(),
    val total: Int = 0,
    val totalMillis: Long = 0,
) {
    val passed: Int get() = results.count { it.passed }
    val finished: Boolean get() = !running && results.size == total && total > 0
}

class ReleaseViewModel(application: Application) : AndroidViewModel(application) {
    private val runner = SmokeTestRunner(application)
    private val _state = MutableStateFlow(ReleaseUiState(total = runner.checks.size))
    val state: StateFlow<ReleaseUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val build = withContext(Dispatchers.IO) { BuildInspector.inspect(application) }
            _state.update { it.copy(build = build, readiness = BuildInspector.readiness(build)) }
        }
    }

    fun runSmokeTests() {
        if (_state.value.running) return
        viewModelScope.launch {
            _state.update { it.copy(running = true, results = emptyList(), totalMillis = 0) }
            val started = System.nanoTime()
            runner.run { result -> _state.update { it.copy(results = it.results + result) } }
            _state.update { it.copy(running = false, totalMillis = (System.nanoTime() - started) / 1_000_000) }
        }
    }
}
