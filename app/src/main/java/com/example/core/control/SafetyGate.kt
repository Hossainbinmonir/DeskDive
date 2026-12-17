package com.example.core.control

import com.example.core.model.ControlUpdate
import com.example.core.model.DeskAction
import com.example.core.model.Target
import kotlin.math.abs

/**
 * Exact port of src/control/gate.rs.
 * Destructive proposals are held in Reviewing before any motor or native action runs.
 */
object SafetyGate {

    private const val REPEAT_ACTION_LIMIT = 4
    private const val REPEAT_CLICK_TOLERANCE = 0.008 + 1e-9

    private val SHELL_COMMANDS = setOf(
        "rm", "rmdir", "del", "erase", "shred", "unlink", "mkfs", "dd",
        "wipefs", "truncate", "chmod", "chown", "chgrp", "setfacl",
        "remove-item", "diskpart", "icacls", "revoke", "grant"
    )

    private val DESTRUCTIVE_WORDS = setOf(
        "delete", "remove", "trash", "erase", "send", "submit", "purchase",
        "buy", "pay", "checkout", "publish", "grant", "revoke",
        "permissions", "permission", "approve", "allow"
    )

    sealed class Decision {
        data object Allow : Decision()
        data class Review(val reviewId: Long, val deadlineMs: Long, val summary: String) : Decision()
        data class Block(val reason: String) : Decision()
    }

    class RepeatGuard {
        private var last: ControlUpdate? = null
        private var streak: Int = 0

        fun blocks(update: ControlUpdate): Boolean {
            if (last != null && identical(last!!, update)) {
                streak += 1
            } else {
                streak = 1
            }
            last = update
            return streak >= REPEAT_ACTION_LIMIT
        }

        fun reset() {
            last = null
            streak = 0
        }

        private fun identical(a: ControlUpdate, b: ControlUpdate): Boolean {
            if (a is ControlUpdate.Ready && b is ControlUpdate.Ready) {
                val actA = a.action
                val actB = b.action
                if (actA is DeskAction.Click && actB is DeskAction.Click &&
                    actA.target is Target.Point && actB.target is Target.Point
                ) {
                    return actA.button == actB.button &&
                        actA.count == actB.count &&
                        abs(actA.target.point.x - actB.target.point.x) <= REPEAT_CLICK_TOLERANCE &&
                        abs(actA.target.point.y - actB.target.point.y) <= REPEAT_CLICK_TOLERANCE
                }
            }
            return a == b
        }
    }

    fun isShellDestructive(text: String): Boolean =
        text.lowercase()
            .split(Regex("[^a-z0-9-]+"))
            .any { it in SHELL_COMMANDS }

    fun isDestructiveLabel(label: String): Boolean =
        label.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .any { it in DESTRUCTIVE_WORDS }

    fun actsOnDesktop(update: ControlUpdate): Boolean = when (update) {
        is ControlUpdate.SemanticAction -> true
        is ControlUpdate.Ready -> when (update.action) {
            is DeskAction.Move,
            is DeskAction.Click,
            is DeskAction.Drag,
            is DeskAction.Scroll,
            is DeskAction.Key,
            is DeskAction.Text -> true
            is DeskAction.Inspect,
            is DeskAction.Wait,
            is DeskAction.Stop,
            is DeskAction.Circle,
            is DeskAction.Box,
            is DeskAction.Arrow,
            is DeskAction.Label,
            is DeskAction.Clear -> false
        }
        is ControlUpdate.SceneDelta, is ControlUpdate.Cancelled -> false
    }

    fun classify(
        update: ControlUpdate,
        reviewId: Long,
        timeoutMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): Decision {
        val needsReview = when (update) {
            is ControlUpdate.Ready -> when (val action = update.action) {
                is DeskAction.Key -> {
                    if (action.chord.isEmpty() || action.chord.any { it.isBlank() }) {
                        return Decision.Block("Empty key chord")
                    }
                    val joined = action.chord.joinToString("+").lowercase()
                    joined.split('+', ' ').any { key ->
                        key in setOf("delete", "del", "backspace") ||
                            ((key == "enter" || key == "return") && '+' in joined)
                    }
                }
                is DeskAction.Text -> isShellDestructive(action.text)
                is DeskAction.Click -> (action.target as? Target.Query)?.let { isDestructiveLabel(it.query) } ?: false
                is DeskAction.Drag -> (action.to as? Target.Query)?.let { isDestructiveLabel(it.query) } ?: false
                else -> false
            }
            is ControlUpdate.SemanticAction -> {
                isDestructiveLabel(update.intent) ||
                    isShellDestructive(update.target) ||
                    isDestructiveLabel(update.target) ||
                    isDestructiveLabel(update.expectedEffect)
            }
            else -> false
        }

        return if (needsReview) {
            Decision.Review(
                reviewId = reviewId,
                deadlineMs = nowMs + timeoutMs,
                summary = summarize(update)
            )
        } else {
            Decision.Allow
        }
    }

    fun summarize(update: ControlUpdate): String {
        val raw = when (update) {
            is ControlUpdate.Ready -> when (val a = update.action) {
                is DeskAction.Key -> a.chord.joinToString("+")
                is DeskAction.Text -> "Type ${a.text}"
                is DeskAction.Click -> when (a.target) {
                    is Target.Query -> "Click ${a.target.query}"
                    is Target.Point -> "Click (${"%.2f".format(a.target.point.x)}, ${"%.2f".format(a.target.point.y)})"
                }
                is DeskAction.Drag -> when (a.to) {
                    is Target.Query -> "Drag to ${a.to.query}"
                    is Target.Point -> "Drag to (${"%.2f".format(a.to.point.x)}, ${"%.2f".format(a.to.point.y)})"
                }
                else -> "Confirm action?"
            }
            is ControlUpdate.SemanticAction -> {
                if (isDestructiveLabel(update.expectedEffect)) update.expectedEffect
                else "${update.intent} ${update.target}"
            }
            else -> "Confirm action?"
        }
        return raw.trim().replace(Regex("\\s+"), " ")
    }

    fun checkDrift(beforeRevision: Long, afterRevision: Long, beforeObs: Long, afterObs: Long): Decision {
        return if (beforeRevision != afterRevision || beforeObs != afterObs) {
            Decision.Block("Screen changed before confirmation. Action cancelled for safety.")
        } else {
            Decision.Allow
        }
    }
}
