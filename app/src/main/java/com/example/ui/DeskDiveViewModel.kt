package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.control.ControlOwner
import com.example.core.model.BenchReport
import com.example.core.model.ControlResult
import com.example.core.model.ControlUiSnapshot
import com.example.core.model.DoctorReport
import com.example.core.model.RoutingConfig
import com.example.core.model.RoutingPreset
import com.example.core.routing.BenchRunner
import com.example.core.routing.BrainClient
import com.example.core.routing.DoctorRunner
import com.example.core.routing.McpEngine
import com.example.core.routing.RoutingRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class DeskDiveViewModel(application: Application) : AndroidViewModel(application) {

    val routingRepo = RoutingRepository(application)
    val controlOwner = ControlOwner(viewModelScope)
    private val brainClient = BrainClient(routingRepo)
    private val doctorRunner = DoctorRunner(application, routingRepo)
    private val benchRunner = BenchRunner(controlOwner, brainClient)
    val mcpEngine = McpEngine(controlOwner)

    val controlState: StateFlow<ControlUiSnapshot> = controlOwner.state
    val routingConfig: StateFlow<RoutingConfig> = routingRepo.config
    val tomlText: StateFlow<String> = routingRepo.tomlText
    val parseError: StateFlow<String?> = routingRepo.parseError
    val storedKeys: StateFlow<Set<String>> = routingRepo.storedKeyNames
    val presets: List<RoutingPreset> = routingRepo.presets

    private val _commandInput = MutableStateFlow("")
    val commandInput: StateFlow<String> = _commandInput.asStateFlow()

    private val _assistantReply = MutableStateFlow<String?>(null)
    val assistantReply: StateFlow<String?> = _assistantReply.asStateFlow()

    private val _isPlanning = MutableStateFlow(false)
    val isPlanning: StateFlow<Boolean> = _isPlanning.asStateFlow()

    private val _doctorReport = MutableStateFlow<DoctorReport?>(null)
    val doctorReport: StateFlow<DoctorReport?> = _doctorReport.asStateFlow()

    private val _isDoctorRunning = MutableStateFlow(false)
    val isDoctorRunning: StateFlow<Boolean> = _isDoctorRunning.asStateFlow()

    private val _benchReport = MutableStateFlow<BenchReport?>(null)
    val benchReport: StateFlow<BenchReport?> = _benchReport.asStateFlow()

    private val _benchProgress = MutableStateFlow<String?>(null)
    val benchProgress: StateFlow<String?> = _benchProgress.asStateFlow()

    private val _mcpHost = MutableStateFlow("claude")
    val mcpHost: StateFlow<String> = _mcpHost.asStateFlow()

    private val _mcpRequest = MutableStateFlow(SAMPLE_MCP_OBSERVE)
    val mcpRequest: StateFlow<String> = _mcpRequest.asStateFlow()

    private val _mcpResponse = MutableStateFlow("")
    val mcpResponse: StateFlow<String> = _mcpResponse.asStateFlow()

    init {
        runDoctor()
    }

    fun onCommandInputChange(text: String) {
        _commandInput.value = text
    }

    fun beginEdit() {
        viewModelScope.launch { controlOwner.beginEdit() }
    }

    fun cancelEdit() {
        viewModelScope.launch { controlOwner.cancelEdit() }
    }

    fun setListening(listening: Boolean) {
        viewModelScope.launch { controlOwner.setListening(listening) }
    }

    fun submitCommand(overrideText: String? = null) {
        val text = (overrideText ?: _commandInput.value).trim()
        if (text.isEmpty()) return
        if (overrideText == null) _commandInput.value = ""

        viewModelScope.launch {
            _isPlanning.value = true
            try {
                if (controlOwner.currentStatus().state.isBlockedForAutomation) {
                    controlOwner.resume()
                }
                val snap = controlOwner.state.value
                val outcome = brainClient.plan(
                    prompt = text,
                    activeWindow = snap.activeWindowTitle,
                    config = routingConfig.value
                )
                _assistantReply.value = "${outcome.sourceLabel} (${outcome.latencyMs} ms): ${outcome.assistantMessage}"
                for (update in outcome.updates) {
                    val env = controlOwner.nextEnvelope("brain-${System.currentTimeMillis() % 10000}")
                    val res = controlOwner.submit(env, update)
                    if (res is ControlResult.Nack && res.reviewId != null) {
                        break
                    }
                }
            } finally {
                _isPlanning.value = false
            }
        }
    }

    fun onStopTap() {
        viewModelScope.launch { controlOwner.onStopOrEscapeTap() }
    }

    fun onResumeTap() {
        viewModelScope.launch { controlOwner.resume() }
    }

    fun onConfirmReview(reviewId: Long) {
        viewModelScope.launch { controlOwner.confirmReview(reviewId) }
    }

    fun onCancelReview(reviewId: Long) {
        viewModelScope.launch { controlOwner.cancelReview(reviewId) }
    }

    fun onPhysicalTakeover(dx: Float, dy: Float) {
        viewModelScope.launch { controlOwner.onPhysicalTakeover(dx, dy) }
    }

    fun simulateDrift() {
        viewModelScope.launch { controlOwner.simulateScreenDrift() }
    }

    fun updateHudOptions(topOffsetPx: Int, scale: Float, headless: Boolean) {
        viewModelScope.launch { controlOwner.updateHudSettings(topOffsetPx, scale, headless) }
    }

    fun applyPreset(preset: RoutingPreset) {
        routingRepo.applyPreset(preset)
    }

    fun updateRoute(role: String, profileName: String) {
        routingRepo.updateRoute(role, profileName)
    }

    fun updateToml(source: String) {
        routingRepo.updateToml(source)
    }

    fun saveCredential(envName: String, secret: String) {
        routingRepo.setCredential(envName, secret)
    }

    fun runDoctor() {
        if (_isDoctorRunning.value) return
        viewModelScope.launch {
            _isDoctorRunning.value = true
            try {
                val snap = controlOwner.state.value
                _doctorReport.value = doctorRunner.run(
                    config = routingConfig.value,
                    hudTopOffsetPx = snap.hudTopOffsetPx,
                    hudScale = snap.hudScale
                )
            } finally {
                _isDoctorRunning.value = false
            }
        }
    }

    fun runBench(includeGui20: Boolean = true) {
        if (_benchProgress.value != null) return
        viewModelScope.launch {
            try {
                if (controlOwner.currentStatus().state.isBlockedForAutomation) {
                    controlOwner.resume()
                }
                _benchReport.value = benchRunner.run(
                    config = routingConfig.value,
                    includeGui20 = includeGui20
                ) { step ->
                    _benchProgress.value = step
                }
            } finally {
                _benchProgress.value = null
            }
        }
    }

    fun setMcpHost(host: String) {
        _mcpHost.value = host
    }

    fun setMcpRequest(payload: String) {
        _mcpRequest.value = payload
    }

    fun dispatchMcpRequest() {
        viewModelScope.launch {
            _mcpResponse.value = mcpEngine.handleJsonRpc(_mcpRequest.value)
        }
    }

    companion object {
        val SAMPLE_MCP_OBSERVE = """
            {
              "jsonrpc": "2.0",
              "id": 1,
              "method": "tools/call",
              "params": {
                "name": "desktop_observe",
                "arguments": {}
              }
            }
        """.trimIndent()

        val SAMPLE_MCP_ANNOTATE = """
            {
              "jsonrpc": "2.0",
              "id": 2,
              "method": "tools/call",
              "params": {
                "name": "overlay_annotate",
                "arguments": {
                  "shapes": [
                    { "circle": { "center": { "x": 0.42, "y": 0.44 }, "radius_px": 36 } },
                    { "label": { "at": { "x": 0.42, "y": 0.30 }, "text": "MCP Target" } }
                  ]
                }
              }
            }
        """.trimIndent()

        val SAMPLE_MCP_DESTRUCTIVE = """
            {
              "jsonrpc": "2.0",
              "id": 3,
              "method": "tools/call",
              "params": {
                "name": "desktop_act",
                "arguments": {
                  "action": {
                    "click": {
                      "target": { "query": "Delete Canvas" },
                      "button": "left",
                      "count": 1
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val SAMPLE_MCP_ILLEGAL_CONFIRM = """
            {
              "jsonrpc": "2.0",
              "id": 4,
              "method": "tools/call",
              "params": {
                "name": "desktop_act",
                "arguments": {
                  "confirm": true,
                  "action": {
                    "click": {
                      "target": { "query": "Publish Post" },
                      "button": "left",
                      "count": 1
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val SAMPLE_MCP_STOP = """
            {
              "jsonrpc": "2.0",
              "id": 5,
              "method": "tools/call",
              "params": {
                "name": "session_stop",
                "arguments": {}
              }
            }
        """.trimIndent()
    }
}
