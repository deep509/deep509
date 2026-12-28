package com.deep509.voxpilot.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deep509.voxpilot.core.AgentPhase
import com.deep509.voxpilot.ui.theme.VoxColors

@Composable
fun VoiceOrb(
    phase: AgentPhase,
    micRmsDb: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 112.dp
) {
    val transition = rememberInfiniteTransition(label = "orb")
    val pulse by transition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (phase == AgentPhase.IDLE) 2400 else 850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rotation"
    )

    val rmsScale by animateFloatAsState(
        targetValue = if (phase == AgentPhase.LISTENING) {
            1f + (micRmsDb.coerceIn(0f, 12f) / 48f)
        } else 1f,
        animationSpec = tween(80),
        label = "rms"
    )

    val primaryColor by animateColorAsState(
        targetValue = when (phase) {
            AgentPhase.IDLE -> VoxColors.Cyan
            AgentPhase.LISTENING -> Color(0xFF38BDF8)
            AgentPhase.THINKING -> VoxColors.Violet
            AgentPhase.ACTING -> VoxColors.Emerald
            AgentPhase.SPEAKING -> VoxColors.Indigo
            AgentPhase.AWAITING_CONFIRMATION -> VoxColors.Amber
            AgentPhase.ERROR -> VoxColors.Rose
        },
        label = "primaryColor"
    )

    val secondaryColor by animateColorAsState(
        targetValue = when (phase) {
            AgentPhase.IDLE -> VoxColors.Violet
            AgentPhase.LISTENING -> VoxColors.Cyan
            AgentPhase.THINKING -> Color(0xFFEC4899)
            AgentPhase.ACTING -> VoxColors.Cyan
            AgentPhase.SPEAKING -> VoxColors.Cyan
            AgentPhase.AWAITING_CONFIRMATION -> VoxColors.Rose
            AgentPhase.ERROR -> Color(0xFF991B1B)
        },
        label = "secondaryColor"
    )

    Box(
        modifier = modifier
            .size(size * 1.48f)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        // Outer ambient halo + spinning arc when active
        Canvas(
            modifier = Modifier
                .size(size * 1.42f)
                .scale(pulse * rmsScale)
        ) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(primaryColor.copy(alpha = 0.28f), Color.Transparent)
                )
            )
            if (phase == AgentPhase.THINKING || phase == AgentPhase.ACTING || phase == AgentPhase.LISTENING) {
                drawArc(
                    color = primaryColor.copy(alpha = 0.85f),
                    startAngle = rotation,
                    sweepAngle = 110f,
                    useCenter = false,
                    style = Stroke(width = 6f, cap = StrokeCap.Round)
                )
                drawArc(
                    color = secondaryColor.copy(alpha = 0.65f),
                    startAngle = rotation + 180f,
                    sweepAngle = 80f,
                    useCenter = false,
                    style = Stroke(width = 4f, cap = StrokeCap.Round)
                )
            } else {
                drawCircle(
                    color = primaryColor.copy(alpha = 0.24f),
                    style = Stroke(width = 2.5f)
                )
            }
        }

        // Core glowing gradient orb
        Box(
            modifier = Modifier
                .size(size)
                .scale(rmsScale)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        colors = listOf(primaryColor, secondaryColor)
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            val icon = when (phase) {
                AgentPhase.IDLE -> Icons.Rounded.Mic
                AgentPhase.LISTENING -> Icons.Rounded.GraphicEq
                AgentPhase.THINKING -> Icons.Rounded.AutoAwesome
                AgentPhase.ACTING -> Icons.Rounded.Check
                AgentPhase.SPEAKING -> Icons.Rounded.GraphicEq
                AgentPhase.AWAITING_CONFIRMATION -> Icons.Rounded.Warning
                AgentPhase.ERROR -> Icons.Rounded.Close
            }
            Icon(
                imageVector = icon,
                contentDescription = "Voice command trigger",
                tint = Color.White,
                modifier = Modifier.size(size * 0.42f)
            )
        }
    }
}
