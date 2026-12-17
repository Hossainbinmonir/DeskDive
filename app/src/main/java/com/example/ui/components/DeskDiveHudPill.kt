package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.model.ControlUiSnapshot
import com.example.core.model.SessionState
import com.example.ui.theme.LocalDeskDiveColors

/**
 * High-fidelity Compose rendition of DeskDive's floating HUD Pill
 * (mirrors src/overlay/render.rs & src/overlay/layout.rs).
 */
@Composable
fun DeskDiveHudPill(
    snapshot: ControlUiSnapshot,
    commandInput: String,
    isPlanning: Boolean,
    onCommandChange: (String) -> Unit,
    onSubmitCommand: () -> Unit,
    onBeginEdit: () -> Unit,
    onStopClick: () -> Unit,
    onResumeClick: () -> Unit,
    onConfirmReview: (Long) -> Unit,
    onCancelReview: (Long) -> Unit,
    onMicClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hudColors = LocalDeskDiveColors.current
    val state = snapshot.status.state
    val reviewPrompt = snapshot.reviewPrompt

    val orbColor = when (state) {
        SessionState.RUNNING -> hudColors.runningOrb
        SessionState.LISTENING, SessionState.EDITING -> hudColors.listeningOrb
        SessionState.REVIEWING, SessionState.PAUSED -> hudColors.reviewOrb
        SessionState.READY -> hudColors.readyOrb
        SessionState.TERMINATED -> hudColors.terminatedOrb
    }

    val breatheTransition = rememberInfiniteTransition(label = "orb_breathe")
    val pulse by breatheTransition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orb_pulse"
    )
    val shouldBreathe = state == SessionState.RUNNING || state == SessionState.LISTENING

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("hud_pill_surface"),
        shape = RoundedCornerShape(24.dp),
        color = hudColors.hudBackground,
        border = BorderStroke(1.25.dp, hudColors.hudRim),
        tonalElevation = 8.dp,
        shadowElevation = 10.dp
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Top status row: Glowing orb + Status/Phase + Stop/Resume controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Status Orb (48dp touch target)
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(
                            onClick = {
                                when (state) {
                                    SessionState.PAUSED, SessionState.TERMINATED -> onResumeClick()
                                    SessionState.REVIEWING -> Unit
                                    else -> onBeginEdit()
                                }
                            }
                        )
                        .testTag("hud_orb_button"),
                    contentAlignment = Alignment.Center
                ) {
                    val glowAlpha = if (shouldBreathe) 0.16f + 0.22f * pulse else 0.18f
                    val glowSize = if (shouldBreathe) (24f + 6f * pulse).dp else 22.dp
                    Box(
                        modifier = Modifier
                            .size(glowSize)
                            .clip(CircleShape)
                            .background(orbColor.copy(alpha = glowAlpha))
                    )
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(orbColor)
                    )
                }

                // Status / Phase / Reviewing Title
                Column(modifier = Modifier.weight(1f)) {
                    val primaryText = snapshot.phase?.label ?: state.label
                    Text(
                        text = primaryText,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = hudColors.hudInk
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = when {
                        state == SessionState.REVIEWING && reviewPrompt != null -> {
                            val sec = snapshot.reviewRemainingSec ?: 0
                            "Auto-cancels in ${sec}s · ${reviewPrompt.summary}"
                        }
                        isPlanning -> "Routing to ${snapshot.activeWindowTitle}..."
                        else -> "gen ${snapshot.status.generationId} · rev ${snapshot.status.sceneRevision} · HUD excluded"
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = if (state == SessionState.REVIEWING) hudColors.reviewOrb else hudColors.hudMuted
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (state == SessionState.PAUSED || state == SessionState.TERMINATED || state == SessionState.EDITING) {
                    Button(
                        onClick = onResumeClick,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("hud_resume_button"),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = hudColors.vermilion,
                            contentColor = hudColors.hudInk
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = "Resume session",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Resume", style = MaterialTheme.typography.labelLarge)
                    }
                }

                if (state != SessionState.TERMINATED) {
                    Button(
                        onClick = onStopClick,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("hud_stop_button"),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = hudColors.stopCrimson,
                            contentColor = hudColors.hudInk
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Stop,
                            contentDescription = "Stop automation",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Stop", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            // Bottom row: either Confirm/Cancel Safety Gate OR Command Editor
            AnimatedContent(targetState = state == SessionState.REVIEWING && reviewPrompt != null, label = "hud_bottom") { isReviewing ->
                if (isReviewing && reviewPrompt != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            color = hudColors.hudInput,
                            border = BorderStroke(1.dp, hudColors.reviewOrb.copy(alpha = 0.6f))
                        ) {
                            Text(
                                text = reviewPrompt.summary,
                                style = MaterialTheme.typography.bodySmall.copy(color = hudColors.hudInk),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            )
                        }
                        Button(
                            onClick = { onCancelReview(reviewPrompt.reviewId) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("hud_cancel_button"),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = hudColors.hudCancelBg,
                                contentColor = hudColors.hudInk
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text("Cancel", style = MaterialTheme.typography.labelLarge)
                        }
                        Button(
                            onClick = { onConfirmReview(reviewPrompt.reviewId) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("hud_confirm_button"),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = hudColors.hudInk,
                                contentColor = hudColors.hudBackground
                            ),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            Text("Confirm", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                            color = hudColors.hudInput,
                            border = BorderStroke(
                                width = if (state == SessionState.EDITING) 1.5.dp else 1.dp,
                                color = if (state == SessionState.EDITING) hudColors.vermilion else hudColors.hudRim
                            )
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (commandInput.isEmpty()) {
                                    Text(
                                        text = "Ask DeskDive to do something...",
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            color = hudColors.hudMuted,
                                            fontSize = 13.sp
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                BasicTextField(
                                    value = commandInput,
                                    onValueChange = onCommandChange,
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                                        color = hudColors.hudInk,
                                        fontSize = 13.sp
                                    ),
                                    cursorBrush = SolidColor(hudColors.vermilion),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                    keyboardActions = KeyboardActions(onSend = { onSubmitCommand() }),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("hud_command_input")
                                )
                            }
                        }

                        IconButton(
                            onClick = onMicClick,
                            modifier = Modifier.testTag("hud_mic_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Mic,
                                contentDescription = "Voice command",
                                tint = if (state == SessionState.LISTENING) hudColors.vermilion else hudColors.hudInk,
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        IconButton(
                            onClick = onSubmitCommand,
                            enabled = commandInput.isNotBlank() && !isPlanning,
                            modifier = Modifier.testTag("hud_send_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Run command",
                                tint = if (commandInput.isNotBlank()) hudColors.vermilion else hudColors.hudMuted,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
