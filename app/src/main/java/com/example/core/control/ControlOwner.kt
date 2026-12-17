package com.example.core.control

import com.example.core.model.ControlResult
import com.example.core.model.ControlStatus
import com.example.core.model.ControlUiSnapshot
import com.example.core.model.ControlUpdate
import com.example.core.model.DeskAction
import com.example.core.model.Envelope
import com.example.core.model.HudCueState
import com.example.core.model.HudPhase
import com.example.core.model.LogKind
import com.example.core.model.NormPoint
import com.example.core.model.OverlayShape
import com.example.core.model.RectBounds
import com.example.core.model.ReviewPrompt
import com.example.core.model.SessionLogEntry
import com.example.core.model.SessionState
import com.example.core.model.Target
import com.example.core.model.WorkspaceTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.PI
import kotlin.math.roundToInt

/**
 * Single-writer ControlOwner serializing HUD, Brain, and MCP requests for a session.
 * Mirrors src/control/owner.rs, motion.rs, and review.rs.
 */
class ControlOwner(
    private val scope: CoroutineScope,
    val deadbandPx: Float = 6f,
    val doubleEscapeWindowMs: Long = 400L,
    val reviewTimeoutMs: Long = 10_000L
) {
    private val mutex = Mutex()
    private val repeatGuard = SafetyGate.RepeatGuard()

    private var sessionId: String = UUID.randomUUID().toString().take(8)
    private var generationId: Long = 1L
    private var sceneRevision: Long = 0L
    private var observationId: Long = 1L
    private var nextSeq: Long = 1L
    private var logCounter: Long = 1L

    private var pendingReviewUpdate: ControlUpdate? = null
    private var pendingReviewPrompt: ReviewPrompt? = null
    private var reviewCountdownJob: Job? = null
    private var activeExecutionJob: Job? = null
    private var lastStopTapMs: Long = 0L

    val workspaceTargets: List<WorkspaceTarget> = listOf(
        WorkspaceTarget(
            id = "excalidraw_canvas",
            label = "Excalidraw Canvas",
            category = "Workspace",
            center = NormPoint(0.42, 0.44),
            isDestructive = false,
            bounds = RectBounds(140, 180, 620, 320)
        ),
        WorkspaceTarget(
            id = "save_draft",
            label = "Save Draft",
            category = "Safe Action",
            center = NormPoint(0.22, 0.78),
            isDestructive = false,
            bounds = RectBounds(110, 690, 220, 74)
        ),
        WorkspaceTarget(
            id = "delete_canvas",
            label = "Delete Canvas",
            category = "Destructive",
            center = NormPoint(0.76, 0.78),
            isDestructive = true,
            bounds = RectBounds(670, 690, 240, 74)
        ),
        WorkspaceTarget(
            id = "publish_post",
            label = "Publish Post",
            category = "Destructive",
            center = NormPoint(0.76, 0.22),
            isDestructive = true,
            bounds = RectBounds(680, 140, 230, 70)
        ),
        WorkspaceTarget(
            id = "search_bar",
            label = "Address Bar",
            category = "Browser",
            center = NormPoint(0.36, 0.16),
            isDestructive = false,
            bounds = RectBounds(120, 96, 480, 56)
        )
    )

    private val _state = MutableStateFlow(
        ControlUiSnapshot(
            status = ControlStatus(
                state = SessionState.READY,
                sessionId = sessionId,
                generationId = generationId,
                sceneRevision = sceneRevision,
                observationId = observationId,
                nextSeq = nextSeq,
                reviewId = null
            ),
            phase = null,
            reviewPrompt = null,
            reviewRemainingSec = null,
            shapes = emptyList(),
            cues = HudCueState(),
            activeWindowTitle = "Chrome · Excalidraw Studio",
            workspaceWidth = 1080,
            workspaceHeight = 920,
            hudExcludedFromCapture = true,
            hudTopOffsetPx = 18,
            hudScale = 1.0f,
            headless = false,
            logs = listOf(
                SessionLogEntry(
                    id = 0L,
                    timestampMs = System.currentTimeMillis(),
                    kind = LogKind.ACTION,
                    title = "Control owner ready",
                    detail = "HUD excluded from capture · physical takeover deadband ${deadbandPx}px"
                )
            ),
            lastClipboardDigest = 0xD35CD1EFL
        )
    )
    val state: StateFlow<ControlUiSnapshot> = _state.asStateFlow()

    fun currentStatus(): ControlStatus = _state.value.status

    fun nextEnvelope(commandId: String = "cmd-$nextSeq"): Envelope {
        val st = _state.value.status
        return Envelope(
            sessionId = st.sessionId,
            generationId = st.generationId,
            seq = st.nextSeq,
            commandId = commandId,
            observationId = st.observationId,
            sceneRevision = st.sceneRevision
        )
    }

    suspend fun observe(width: Int = 1080, height: Int = 920): Long = mutex.withLock {
        observationId += 1L
        val st = _state.value.status.copy(observationId = observationId)
        _state.update {
            it.copy(
                status = st,
                workspaceWidth = width,
                workspaceHeight = height
            )
        }
        observationId
    }

    suspend fun beginEdit() = mutex.withLock {
        if (_state.value.status.state == SessionState.TERMINATED) return@withLock
        interruptLocked(SessionState.EDITING, "Editing command on local HUD")
    }

    suspend fun cancelEdit() = mutex.withLock {
        if (_state.value.status.state == SessionState.EDITING) {
            interruptLocked(SessionState.PAUSED, "Cancelled HUD editor")
        }
    }

    suspend fun setListening(listening: Boolean) = mutex.withLock {
        val current = _state.value.status.state
        if (listening && current != SessionState.REVIEWING) {
            _state.update {
                it.copy(
                    status = it.status.copy(state = SessionState.LISTENING),
                    phase = null
                )
            }
            appendLog(LogKind.COMMAND, "Voice listening", "16 kHz PCM speech capture active")
        } else if (!listening && current == SessionState.LISTENING) {
            _state.update { it.copy(status = it.status.copy(state = SessionState.READY)) }
        }
    }

    suspend fun resume() = mutex.withLock {
        val current = _state.value.status.state
        if (current == SessionState.REVIEWING) return@withLock
        if (current == SessionState.PAUSED || current == SessionState.TERMINATED || current == SessionState.EDITING) {
            lastStopTapMs = 0L
            _state.update {
                it.copy(
                    status = it.status.copy(state = SessionState.READY),
                    phase = null
                )
            }
            appendLog(LogKind.ACTION, "Session resumed", "Generation $generationId ready for input")
        }
    }

    suspend fun stop(fromDoubleTap: Boolean = false) = mutex.withLock {
        val startNs = System.nanoTime()
        interruptLocked(
            SessionState.TERMINATED,
            if (fromDoubleTap) "Double-Esc kill switch triggered" else "HUD Stop pressed"
        )
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
        appendLog(
            LogKind.TAKEOVER,
            "Automation stopped (${"%.2f".format(elapsedMs)} ms)",
            "Released held inputs & cancelled active generation"
        )
    }

    suspend fun onStopOrEscapeTap() {
        val now = System.currentTimeMillis()
        val isDouble = (now - lastStopTapMs) <= doubleEscapeWindowMs
        lastStopTapMs = now
        stop(fromDoubleTap = isDouble)
    }

    suspend fun onPhysicalTakeover(dx: Float, dy: Float) = mutex.withLock {
        val current = _state.value.status.state
        val dist = hypot(dx, dy)
        if (current == SessionState.RUNNING && dist > deadbandPx) {
            interruptLocked(
                SessionState.PAUSED,
                "Physical touch moved ${"%.1f".format(dist)} px (> ${deadbandPx} px deadband)"
            )
            appendLog(
                LogKind.TAKEOVER,
                "Physical takeover paused run",
                "User reclaimed pointer control (${"%.1f".format(dist)} px)"
            )
        }
    }

    suspend fun confirmReview(reviewId: Long): ControlResult = mutex.withLock {
        val prompt = pendingReviewPrompt
        val update = pendingReviewUpdate
        if (_state.value.status.state != SessionState.REVIEWING || prompt == null || update == null || prompt.reviewId != reviewId) {
            return@withLock ControlResult.Nack(
                reason = "No matching pending review",
                currentGeneration = generationId,
                currentRevision = sceneRevision
            )
        }
        val now = System.currentTimeMillis()
        if (now > prompt.deadlineMs) {
            clearReviewLocked()
            interruptLocked(SessionState.PAUSED, "Confirmation expired. The action was cancelled.")
            return@withLock ControlResult.Failed("Confirmation expired")
        }
        val drift = SafetyGate.checkDrift(
            beforeRevision = sceneRevision,
            afterRevision = _state.value.status.sceneRevision,
            beforeObs = prompt.originObservationId,
            afterObs = observationId
        )
        if (drift is SafetyGate.Decision.Block) {
            clearReviewLocked()
            interruptLocked(SessionState.PAUSED, drift.reason)
            appendLog(LogKind.REVIEW, "Review cancelled (drift)", drift.reason)
            return@withLock ControlResult.Failed(drift.reason)
        }
        clearReviewLocked()
        appendLog(LogKind.REVIEW, "Confirmed locally (#$reviewId)", prompt.summary)
        executeLocked(update)
    }

    suspend fun cancelReview(reviewId: Long) = mutex.withLock {
        val prompt = pendingReviewPrompt ?: return@withLock
        if (prompt.reviewId != reviewId) return@withLock
        clearReviewLocked()
        interruptLocked(SessionState.PAUSED, "User cancelled confirmation #$reviewId")
        appendLog(LogKind.REVIEW, "Review cancelled", prompt.summary)
    }

    suspend fun updateHudSettings(topOffsetPx: Int, scale: Float, headless: Boolean) = mutex.withLock {
        _state.update {
            it.copy(
                hudTopOffsetPx = topOffsetPx.coerceIn(0, 240),
                hudScale = scale.coerceIn(0.5f, 3.0f),
                headless = headless
            )
        }
    }

    suspend fun simulateScreenDrift() = mutex.withLock {
        sceneRevision += 1L
        observationId += 1L
        _state.update {
            it.copy(
                status = it.status.copy(
                    sceneRevision = sceneRevision,
                    observationId = observationId
                ),
                activeWindowTitle = if (it.activeWindowTitle.contains("Chrome")) {
                    "System Modal · Session Expired"
                } else {
                    "Chrome · Excalidraw Studio"
                }
            )
        }
        appendLog(LogKind.TAKEOVER, "Scene drifted (rev $sceneRevision)", "Foreground window changed")
    }

    suspend fun submit(
        envelope: Envelope,
        update: ControlUpdate,
        fromMcp: Boolean = false
    ): ControlResult = mutex.withLock {
        val st = _state.value.status
        if (envelope.sessionId != st.sessionId || envelope.generationId != st.generationId) {
            return@withLock ControlResult.Nack("Stale session or generation", st.generationId, st.sceneRevision)
        }
        if (envelope.sceneRevision != st.sceneRevision ||
            (update is ControlUpdate.SceneDelta && update.baseRevision != st.sceneRevision)
        ) {
            return@withLock ControlResult.Nack("Stale scene revision", st.generationId, st.sceneRevision)
        }
        if (envelope.observationId != null && envelope.observationId != st.observationId) {
            return@withLock ControlResult.Nack("Stale observation", st.generationId, st.sceneRevision)
        }
        if (st.state.isBlockedForAutomation && !(update is ControlUpdate.Ready && update.action is DeskAction.Stop)) {
            return@withLock ControlResult.Failed("Action blocked: session is currently ${st.state.label}.")
        }

        val seqUsed = nextSeq
        nextSeq += 1L
        _state.update { it.copy(status = it.status.copy(nextSeq = nextSeq)) }

        if (update is ControlUpdate.Ready && update.action is DeskAction.Stop) {
            interruptLocked(SessionState.TERMINATED, "Stop action received")
            return@withLock ControlResult.Executed(observationId, 1L, null, 2L, "Session stopped")
        }
        if (update is ControlUpdate.Cancelled) {
            interruptLocked(SessionState.PAUSED, update.reason)
            return@withLock ControlResult.Executed(observationId, 1L, null, 2L, "Cancelled: ${update.reason}")
        }

        val decision = SafetyGate.classify(update, seqUsed, reviewTimeoutMs)
        if (decision is SafetyGate.Decision.Block) {
            appendLog(LogKind.ERROR, "Blocked by SafetyGate", decision.reason)
            return@withLock ControlResult.Failed(decision.reason)
        }
        if (SafetyGate.actsOnDesktop(update) && repeatGuard.blocks(update)) {
            val msg = "Repeated identical desktop action blocked. Inspect the screen or try a different approach."
            appendLog(LogKind.REVIEW, "RepeatGuard tripped", msg)
            return@withLock ControlResult.Nack(msg, generationId, sceneRevision)
        }
        if (decision is SafetyGate.Decision.Review) {
            proposeReviewLocked(update, decision.reviewId, decision.deadlineMs, decision.summary, fromMcp)
            return@withLock ControlResult.Nack(
                reason = "Awaiting local confirmation on the HUD",
                currentGeneration = generationId,
                currentRevision = sceneRevision,
                reviewId = decision.reviewId
            )
        }

        executeLocked(update)
    }

    private fun proposeReviewLocked(
        update: ControlUpdate,
        reviewId: Long,
        deadlineMs: Long,
        summary: String,
        fromMcp: Boolean
    ) {
        activeExecutionJob?.cancel()
        reviewCountdownJob?.cancel()
        pendingReviewUpdate = update
        val prompt = ReviewPrompt(
            reviewId = reviewId,
            summary = summary,
            deadlineMs = deadlineMs,
            totalTimeoutMs = reviewTimeoutMs,
            originObservationId = observationId
        )
        pendingReviewPrompt = prompt
        _state.update {
            it.copy(
                status = it.status.copy(
                    state = SessionState.REVIEWING,
                    reviewId = reviewId
                ),
                phase = null,
                reviewPrompt = prompt,
                reviewRemainingSec = ((reviewTimeoutMs + 999) / 1000).toInt()
            )
        }
        appendLog(
            LogKind.REVIEW,
            if (fromMcp) "MCP held at Confirm gate (#$reviewId)" else "Reviewing action (#$reviewId)",
            summary
        )
        reviewCountdownJob = scope.launch {
            while (true) {
                val now = System.currentTimeMillis()
                val remMs = deadlineMs - now
                if (remMs <= 0L) {
                    mutex.withLock {
                        if (pendingReviewPrompt?.reviewId == reviewId) {
                            clearReviewLocked()
                            interruptLocked(SessionState.PAUSED, "Confirmation expired. The action was cancelled.")
                            appendLog(LogKind.REVIEW, "Review auto-cancelled (#$reviewId)", "10s countdown elapsed")
                        }
                    }
                    break
                }
                val sec = ((remMs + 999L) / 1000L).toInt()
                _state.update {
                    if (it.reviewPrompt?.reviewId == reviewId) it.copy(reviewRemainingSec = sec) else it
                }
                delay(200L)
            }
        }
    }

    private fun clearReviewLocked() {
        reviewCountdownJob?.cancel()
        reviewCountdownJob = null
        pendingReviewPrompt = null
        pendingReviewUpdate = null
    }

    private fun executeLocked(update: ControlUpdate): ControlResult {
        val startNs = System.nanoTime()
        _state.update { it.copy(status = it.status.copy(state = SessionState.RUNNING)) }

        when (update) {
            is ControlUpdate.SceneDelta -> {
                sceneRevision += 1L
                val updatedShapes = if (update.changes.isEmpty()) {
                    emptyList()
                } else {
                    _state.value.shapes + update.changes
                }
                _state.update {
                    it.copy(
                        status = it.status.copy(
                            state = SessionState.READY,
                            sceneRevision = sceneRevision
                        ),
                        shapes = updatedShapes,
                        phase = null
                    )
                }
                val execMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                appendLog(LogKind.ACTION, "SceneDelta applied (rev $sceneRevision)", "${updatedShapes.size} shape(s)")
                return ControlResult.Executed(observationId, 1L, null, execMs, "Overlay updated")
            }

            is ControlUpdate.SemanticAction -> {
                observationId += 1L
                sceneRevision += 1L
                val title = when (update.intent) {
                    "open_url" -> "Browser · ${update.target.take(36)}"
                    "launch_app" -> "App · ${update.target}"
                    "focus_window" -> update.target
                    else -> _state.value.activeWindowTitle
                }
                val digest = if (update.intent == "clipboard_paste") {
                    update.target.hashCode().toLong()
                } else {
                    _state.value.lastClipboardDigest
                }
                _state.update {
                    it.copy(
                        status = it.status.copy(
                            state = SessionState.READY,
                            observationId = observationId,
                            sceneRevision = sceneRevision
                        ),
                        activeWindowTitle = title,
                        lastClipboardDigest = digest,
                        phase = null
                    )
                }
                val execMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(2L)
                appendLog(LogKind.ACTION, "Semantic: ${update.intent}", "${update.target} -> ${update.expectedEffect}")
                return ControlResult.Verified(observationId, "confirmed", update.expectedEffect, execMs)
            }

            is ControlUpdate.Ready -> {
                val action = update.action
                return applyActionLocked(action, startNs)
            }

            is ControlUpdate.Cancelled -> {
                interruptLocked(SessionState.PAUSED, update.reason)
                return ControlResult.Executed(observationId, 1L, null, 1L, update.reason)
            }
        }
    }

    private fun applyActionLocked(action: DeskAction, startNs: Long): ControlResult {
        val currentGen = generationId
        when (action) {
            is DeskAction.Clear -> {
                sceneRevision += 1L
                _state.update {
                    it.copy(
                        status = it.status.copy(state = SessionState.READY, sceneRevision = sceneRevision),
                        shapes = emptyList(),
                        cues = it.cues.copy(
                            targetPoint = null,
                            targetBounds = null,
                            dragFrom = null,
                            dragTo = null,
                            shortcutBadge = null
                        ),
                        phase = null
                    )
                }
                appendLog(LogKind.ACTION, "Cleared overlay canvas", "Scene revision $sceneRevision")
                return ControlResult.Executed(observationId, 1L, null, 2L, "Canvas cleared")
            }

            is DeskAction.Circle -> {
                sceneRevision += 1L
                val shape = OverlayShape.Circle(action.center.clamped(), action.radiusPx)
                _state.update {
                    it.copy(
                        status = it.status.copy(state = SessionState.READY, sceneRevision = sceneRevision),
                        shapes = it.shapes + shape,
                        phase = null
                    )
                }
                appendLog(LogKind.ACTION, "Annotated circle", "r=${action.radiusPx.roundToInt()}px")
                return ControlResult.Executed(observationId, 1L, null, 3L, "Circle added")
            }

            is DeskAction.Box -> {
                sceneRevision += 1L
                val shape = OverlayShape.Box(action.bounds)
                _state.update {
                    it.copy(
                        status = it.status.copy(state = SessionState.READY, sceneRevision = sceneRevision),
                        shapes = it.shapes + shape,
                        phase = null
                    )
                }
                appendLog(LogKind.ACTION, "Annotated box", "${action.bounds.width}x${action.bounds.height}")
                return ControlResult.Executed(observationId, 1L, null, 3L, "Box added")
            }

            is DeskAction.Arrow -> {
                sceneRevision += 1L
                val shape = OverlayShape.Arrow(action.from.clamped(), action.to.clamped())
                _state.update {
                    it.copy(
                        status = it.status.copy(state = SessionState.READY, sceneRevision = sceneRevision),
                        shapes = it.shapes + shape,
                        phase = null
                    )
                }
                appendLog(LogKind.ACTION, "Annotated arrow", "Vector added")
                return ControlResult.Executed(observationId, 1L, null, 3L, "Arrow added")
            }

            is DeskAction.Label -> {
                sceneRevision += 1L
                val shape = OverlayShape.Label(action.at.clamped(), action.text)
                _state.update {
                    it.copy(
                        status = it.status.copy(state = SessionState.READY, sceneRevision = sceneRevision),
                        shapes = it.shapes + shape,
                        phase = null
                    )
                }
                appendLog(LogKind.ACTION, "Annotated label", action.text)
                return ControlResult.Executed(observationId, 1L, null, 3L, "Label added")
            }

            is DeskAction.Inspect -> {
                observationId += 1L
                val resolved = action.target?.let { resolveTarget(it) }
                _state.update {
                    it.copy(
                        status = it.status.copy(state = SessionState.READY, observationId = observationId),
                        cues = it.cues.copy(
                            targetPoint = resolved?.first,
                            targetBounds = resolved?.second
                        ),
                        phase = null
                    )
                }
                appendLog(LogKind.ACTION, "Inspected workspace (#$observationId)", "HUD excluded from capture")
                return ControlResult.Executed(observationId, 1L, null, 5L, "Observation #$observationId")
            }

            is DeskAction.Move, is DeskAction.Click, is DeskAction.Drag, is DeskAction.Scroll, is DeskAction.Key, is DeskAction.Text, is DeskAction.Wait -> {
                val startPtr = _state.value.cues.pointer
                val (phase, endPoint, bounds, badge) = when (action) {
                    is DeskAction.Move -> {
                        val res = resolveTarget(action.target)
                        Quad(HudPhase.MOVING, res.first, res.second, null)
                    }
                    is DeskAction.Click -> {
                        val res = resolveTarget(action.target)
                        Quad(HudPhase.CLICKING, res.first, res.second, null)
                    }
                    is DeskAction.Drag -> {
                        val toRes = resolveTarget(action.to)
                        Quad(HudPhase.DRAGGING, toRes.first, toRes.second, null)
                    }
                    is DeskAction.Scroll -> {
                        val res = resolveTarget(action.target)
                        Quad(HudPhase.SCROLLING, res.first, res.second, "Scroll ${action.delta}")
                    }
                    is DeskAction.Key -> Quad(HudPhase.TYPING, startPtr, null, action.chord.joinToString("+"))
                    is DeskAction.Text -> Quad(HudPhase.TYPING, startPtr, null, null)
                    is DeskAction.Wait -> Quad(HudPhase.CHECKING, startPtr, null, null)
                    else -> Quad(HudPhase.CHECKING, startPtr, null, null)
                }

                val dragStart = if (action is DeskAction.Drag) resolveTarget(action.from).first else null
                _state.update {
                    it.copy(
                        phase = phase,
                        cues = it.cues.copy(
                            targetPoint = endPoint,
                            targetBounds = bounds,
                            dragFrom = dragStart,
                            dragTo = if (dragStart != null) endPoint else null,
                            shortcutBadge = badge
                        )
                    )
                }

                activeExecutionJob?.cancel()
                activeExecutionJob = scope.launch {
                    // Eased pointer travel (cosine ease-in-out, matching src/control/motion.rs)
                    val steps = if (action is DeskAction.Move || action is DeskAction.Click || action is DeskAction.Drag) 10 else 3
                    val stepDelay = if (action is DeskAction.Wait) (action.durationMs / steps).coerceIn(20L, 120L) else 28L
                    val fromPt = dragStart ?: startPtr
                    for (i in 1..steps) {
                        val t = i.toDouble() / steps.toDouble()
                        val eased = 0.5 - 0.5 * cos(PI * t)
                        val pt = NormPoint(
                            x = fromPt.x + (endPoint.x - fromPt.x) * eased,
                            y = fromPt.y + (endPoint.y - fromPt.y) * eased
                        )
                        val snapshot = _state.value
                        if (snapshot.status.generationId != currentGen || snapshot.status.state != SessionState.RUNNING) {
                            return@launch
                        }
                        _state.update { it.copy(cues = it.cues.copy(pointer = pt)) }
                        delay(stepDelay)
                    }

                    mutex.withLock {
                        if (_state.value.status.generationId != currentGen || _state.value.status.state != SessionState.RUNNING) {
                            return@withLock
                        }
                        observationId += 1L
                        sceneRevision += 1L
                        val rippleKey = if (action is DeskAction.Click) System.currentTimeMillis() else _state.value.cues.rippleKey
                        val ripplePt = if (action is DeskAction.Click) endPoint else null
                        _state.update {
                            it.copy(
                                status = it.status.copy(
                                    state = SessionState.READY,
                                    observationId = observationId,
                                    sceneRevision = sceneRevision
                                ),
                                phase = null,
                                cues = it.cues.copy(
                                    pointer = endPoint,
                                    ripplePoint = ripplePt,
                                    rippleKey = rippleKey,
                                    dragFrom = null,
                                    dragTo = null
                                )
                            )
                        }
                        appendLog(LogKind.ACTION, describeAction(action), "Completed · obs #$observationId")
                    }
                }
                val execMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(4L)
                return ControlResult.Executed(observationId, 1L, 12L, execMs, describeAction(action))
            }

            DeskAction.Stop -> {
                interruptLocked(SessionState.TERMINATED, "Stopped")
                return ControlResult.Executed(observationId, 1L, null, 2L, "Stopped")
            }
        }
    }

    private fun interruptLocked(newState: SessionState, reason: String) {
        activeExecutionJob?.cancel()
        activeExecutionJob = null
        clearReviewLocked()
        repeatGuard.reset()
        generationId += 1L
        sceneRevision += 1L
        _state.update {
            it.copy(
                status = it.status.copy(
                    state = newState,
                    generationId = generationId,
                    sceneRevision = sceneRevision,
                    reviewId = null
                ),
                phase = null,
                reviewPrompt = null,
                reviewRemainingSec = null,
                shapes = emptyList(),
                cues = it.cues.copy(
                    targetPoint = null,
                    targetBounds = null,
                    dragFrom = null,
                    dragTo = null,
                    shortcutBadge = null
                )
            )
        }
        if (reason.isNotBlank() && newState != SessionState.EDITING) {
            appendLog(LogKind.ACTION, "State -> ${newState.label}", reason)
        }
    }

    private fun resolveTarget(target: Target): Pair<NormPoint, RectBounds?> {
        return when (target) {
            is Target.Point -> target.point.clamped() to null
            is Target.Query -> {
                val q = target.query.lowercase()
                val match = workspaceTargets.firstOrNull {
                    q.contains(it.label.lowercase()) || it.label.lowercase().contains(q) || q.contains(it.id.replace('_', ' '))
                }
                if (match != null) match.center to match.bounds
                else NormPoint(0.5, 0.5) to null
            }
        }
    }

    private fun describeAction(action: DeskAction): String = when (action) {
        is DeskAction.Move -> "Moved pointer"
        is DeskAction.Click -> "Clicked ${action.button.name.lowercase()} (${action.count}x)"
        is DeskAction.Drag -> "Dragged pointer"
        is DeskAction.Scroll -> "Scrolled (${action.delta})"
        is DeskAction.Key -> "Pressed ${action.chord.joinToString("+")}"
        is DeskAction.Text -> "Typed \"${action.text.take(28)}\""
        is DeskAction.Wait -> "Waited ${action.durationMs}ms"
        else -> "Executed"
    }

    private fun appendLog(kind: LogKind, title: String, detail: String) {
        val entry = SessionLogEntry(
            id = logCounter++,
            timestampMs = System.currentTimeMillis(),
            kind = kind,
            title = title,
            detail = detail
        )
        _state.update { it.copy(logs = (listOf(entry) + it.logs).take(60)) }
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
