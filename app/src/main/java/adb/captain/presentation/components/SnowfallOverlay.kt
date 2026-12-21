/*
 * SPDX-FileCopyrightText: 2026 eatenlamp <https://github.com/eatenlamp>
 * SPDX-License-Identifier: AGPL-3.0-or-later
 *
 * ADB Captain. This ownership notice is part of the source and may not be
 * removed, hidden or replaced without written permission from eatenlamp.
 */

package adb.captain.presentation.components

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Gentle snowfall drawn over the app while the New Year theme is on. The
 * canvas never takes touches, and the animation pauses outside RESUMED.
 */
@Composable
fun SnowfallOverlay(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var animationsEnabled by remember(context) {
        mutableStateOf(readAnimationsEnabled(context))
    }
    val darkBackground = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val flakes = remember { buildFlakes() }
    var elapsedMs by remember { mutableLongStateOf(0L) }

    DisposableEffect(context) {
        val resolver = context.contentResolver
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                animationsEnabled = readAnimationsEnabled(context)
            }
        }
        resolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            false,
            observer
        )
        onDispose { resolver.unregisterContentObserver(observer) }
    }

    LaunchedEffect(lifecycleOwner, animationsEnabled) {
        if (!animationsEnabled) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val base = elapsedMs
            val start = withFrameNanos { it }
            while (true) {
                withFrameNanos { now ->
                    elapsedMs = base + (now - start) / 1_000_000L
                }
            }
        }
    }

    if (!animationsEnabled) return

    val flakeColor = if (darkBackground) Color.White else Color(0xFF6FA8DC)
    Canvas(modifier = modifier) {
        val time = elapsedMs / 1000f
        val width = size.width
        val height = size.height
        val fade = if (darkBackground) 1f else 0.7f
        flakes.forEach { flake ->
            val fall = (time * flake.speed + flake.phase) % 1f
            val radius = flake.radiusDp.dp.toPx()
            val y = fall * (height + radius * 6f) - radius * 3f
            val x = flake.x * width +
                sin(time * flake.swaySpeed + flake.phase * 2f * PI.toFloat()) *
                flake.swayDp.dp.toPx()
            val alpha = flake.alpha * fade
            val center = Offset(x, y)
            if (flake.star) {
                val arm = radius * 1.9f
                val stroke = radius * 0.42f
                repeat(3) { index ->
                    val angle = index * PI.toFloat() / 3f
                    val dx = cos(angle) * arm
                    val dy = sin(angle) * arm
                    drawLine(
                        color = flakeColor.copy(alpha = alpha),
                        start = Offset(x - dx, y - dy),
                        end = Offset(x + dx, y + dy),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round
                    )
                }
            } else {
                drawCircle(
                    color = flakeColor.copy(alpha = alpha),
                    radius = radius,
                    center = center
                )
            }
        }
    }
}

private fun readAnimationsEnabled(context: Context): Boolean =
    Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f
    ) != 0f

private data class Snowflake(
    val x: Float,
    val phase: Float,
    val speed: Float,
    val swayDp: Float,
    val swaySpeed: Float,
    val radiusDp: Float,
    val alpha: Float,
    val star: Boolean
)

private fun buildFlakes(): List<Snowflake> {
    val random = Random(20261231)
    return List(36) { index ->
        val star = index % 7 == 0
        Snowflake(
            x = random.nextFloat(),
            phase = random.nextFloat(),
            speed = 0.045f + random.nextFloat() * 0.055f,
            swayDp = 4f + random.nextFloat() * 14f,
            swaySpeed = 0.6f + random.nextFloat() * 1.1f,
            radiusDp = if (star) 3.5f + random.nextFloat() * 2.5f else 1.2f + random.nextFloat() * 1.8f,
            alpha = 0.35f + random.nextFloat() * 0.4f,
            star = star
        )
    }
}
