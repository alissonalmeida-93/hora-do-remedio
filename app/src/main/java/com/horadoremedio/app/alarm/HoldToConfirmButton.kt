package com.horadoremedio.app.alarm

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Tremor-tolerant hold-to-confirm button (~1.5s default).
 * Uses awaitEachGesture and checks only button bounds rather than strict 8dp touch slop
 * so elderly users with shaky hands don't accidentally cancel while holding.
 */
@Composable
fun HoldToConfirmButton(
    label: String,
    onConfirmed: () -> Unit,
    modifier: Modifier = Modifier,
    holdDurationMs: Long = 1500L,
    baseColor: Color = Color(0xFF15803D),
    fillColor: Color = Color(0xFF166534),
    contentColor: Color = Color.White
) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var progress by remember { mutableFloatStateOf(0f) }
    var holding by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(68.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(baseColor)
            .pointerInput(label, holdDurationMs) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    holding = true
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    val startMs = System.currentTimeMillis()
                    var completed = false

                    val progressJob = scope.launch {
                        while (holding) {
                            val elapsed = System.currentTimeMillis() - startMs
                            val frac = (elapsed.toFloat() / holdDurationMs.toFloat()).coerceIn(0f, 1f)
                            progress = frac
                            if (frac >= 1f && !completed) {
                                completed = true
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onConfirmed()
                                break
                            }
                            delay(25L)
                        }
                    }

                    try {
                        while (holding) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null || !change.pressed) {
                                break
                            }
                            val p = change.position
                            val inside = p.x >= -24f && p.y >= -24f &&
                                p.x <= size.width + 24f && p.y <= size.height + 24f
                            if (!inside) {
                                break
                            }
                        }
                    } finally {
                        holding = false
                        progressJob.cancel()
                        if (!completed) {
                            progress = 0f
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        if (progress > 0f) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxWidth(progress)
                    .fillMaxHeight()
                    .background(fillColor)
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 16.dp)
        ) {
            Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = null,
                tint = contentColor
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = if (holding) "Continue segurando..." else "$label (segure 1,5s)",
                color = contentColor,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}
