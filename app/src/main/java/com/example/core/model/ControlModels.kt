package com.example.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class NormPoint(
    val x: Double,
    val y: Double
) {
    fun clamped(): NormPoint = NormPoint(
        x = x.coerceIn(0.0, 1.0),
        y = y.coerceIn(0.0, 1.0)
    )
}

@Serializable
data class RectBounds(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int
)

@Serializable
enum class MouseButton {
    @SerialName("left")
    LEFT,
    @SerialName("right")
    RIGHT,
    @SerialName("middle")
    MIDDLE
}

@Serializable
sealed class Target {
    @Serializable
    data class Point(val point: NormPoint) : Target()

    @Serializable
    data class Query(val query: String) : Target()
}

@Serializable
sealed class OverlayShape {
    @Serializable
    data class Circle(val center: NormPoint, val radiusPx: Double) : OverlayShape()

    @Serializable
    data class Box(val bounds: RectBounds) : OverlayShape()

    @Serializable
    data class Arrow(val from: NormPoint, val to: NormPoint) : OverlayShape()

    @Serializable
    data class Label(val at: NormPoint, val text: String) : OverlayShape()
}

@Serializable
sealed class DeskAction {
    data class Move(val target: Target) : DeskAction()
    data class Click(val target: Target, val button: MouseButton = MouseButton.LEFT, val count: Int = 1) : DeskAction()
    data class Drag(val from: Target, val to: Target) : DeskAction()
    data class Scroll(val target: Target, val delta: Int) : DeskAction()
    data class Key(val chord: List<String>) : DeskAction()
    data class Text(val text: String) : DeskAction()
    data class Inspect(val target: Target? = null) : DeskAction()
    data class Wait(val durationMs: Long) : DeskAction()
    data object Stop : DeskAction()
    data class Circle(val center: NormPoint, val radiusPx: Double) : DeskAction()
    data class Box(val bounds: RectBounds) : DeskAction()
    data class Arrow(val from: NormPoint, val to: NormPoint) : DeskAction()
    data class Label(val at: NormPoint, val text: String) : DeskAction()
    data object Clear : DeskAction()
}

@Serializable
sealed class ControlUpdate {
    data class Ready(val action: DeskAction) : ControlUpdate()
    data class SceneDelta(val baseRevision: Long, val changes: List<OverlayShape>) : ControlUpdate()
    data class SemanticAction(
        val intent: String,
        val target: String,
        val expectedEffect: String
    ) : ControlUpdate()
    data class Cancelled(val reason: String) : ControlUpdate()
}

@Serializable
data class Envelope(
    @SerialName("session_id") val sessionId: String,
    @SerialName("generation_id") val generationId: Long,
    val seq: Long,
    @SerialName("command_id") val commandId: String,
    @SerialName("observation_id") val observationId: Long?,
    @SerialName("scene_revision") val sceneRevision: Long
)

@Serializable
enum class SessionState(val label: String) {
    @SerialName("ready")
    READY("Ready"),
    @SerialName("listening")
    LISTENING("Listening"),
    @SerialName("running")
    RUNNING("Running"),
    @SerialName("paused")
    PAUSED("Paused — you have control"),
    @SerialName("editing")
    EDITING("Type a command..."),
    @SerialName("reviewing")
    REVIEWING("Confirm action?"),
    @SerialName("terminated")
    TERMINATED("Stopped");

    val isBlockedForAutomation: Boolean
        get() = this == PAUSED || this == TERMINATED || this == EDITING || this == REVIEWING
}

enum class HudPhase(val label: String) {
    THINKING("Thinking..."),
    LOCATING("Locating..."),
    MOVING("Moving..."),
    CLICKING("Clicking..."),
    DRAGGING("Dragging..."),
    SCROLLING("Scrolling..."),
    TYPING("Typing..."),
    CHECKING("Checking...")
}

data class ReviewPrompt(
    val reviewId: Long,
    val summary: String,
    val deadlineMs: Long,
    val totalTimeoutMs: Long = 10_000L,
    val originObservationId: Long
)

@Serializable
data class ControlStatus(
    val state: SessionState,
    @SerialName("session_id") val sessionId: String,
    @SerialName("generation_id") val generationId: Long,
    @SerialName("scene_revision") val sceneRevision: Long,
    @SerialName("observation_id") val observationId: Long?,
    @SerialName("next_seq") val nextSeq: Long,
    @SerialName("review_id") val reviewId: Long?
)

data class HudCueState(
    val pointer: NormPoint = NormPoint(0.5, 0.5),
    val targetPoint: NormPoint? = null,
    val targetBounds: RectBounds? = null,
    val dragFrom: NormPoint? = null,
    val dragTo: NormPoint? = null,
    val ripplePoint: NormPoint? = null,
    val rippleKey: Long = 0L,
    val shortcutBadge: String? = null
)

data class WorkspaceTarget(
    val id: String,
    val label: String,
    val category: String,
    val center: NormPoint,
    val isDestructive: Boolean,
    val bounds: RectBounds
)

data class SessionLogEntry(
    val id: Long,
    val timestampMs: Long,
    val kind: LogKind,
    val title: String,
    val detail: String
)

enum class LogKind {
    COMMAND,
    ACTION,
    REVIEW,
    TAKEOVER,
    MCP,
    ERROR
}

sealed class ControlResult {
    data class Executed(
        val observationId: Long,
        val queuedMs: Long,
        val groundingMs: Long?,
        val executionMs: Long,
        val detail: String
    ) : ControlResult()

    data class Verified(
        val observationId: Long,
        val verdict: String,
        val reason: String,
        val elapsedMs: Long
    ) : ControlResult()

    data class Failed(val reason: String) : ControlResult()

    data class Nack(
        val reason: String,
        val currentGeneration: Long,
        val currentRevision: Long,
        val reviewId: Long? = null
    ) : ControlResult()
}

data class ControlUiSnapshot(
    val status: ControlStatus,
    val phase: HudPhase?,
    val reviewPrompt: ReviewPrompt?,
    val reviewRemainingSec: Int?,
    val shapes: List<OverlayShape>,
    val cues: HudCueState,
    val activeWindowTitle: String,
    val workspaceWidth: Int,
    val workspaceHeight: Int,
    val hudExcludedFromCapture: Boolean,
    val hudTopOffsetPx: Int,
    val hudScale: Float,
    val headless: Boolean,
    val logs: List<SessionLogEntry>,
    val lastClipboardDigest: Long
)
