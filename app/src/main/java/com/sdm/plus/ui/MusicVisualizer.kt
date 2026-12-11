package com.sdm.plus.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.sdm.plus.R
import com.sdm.plus.player.AudioTap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Looks of the music visualizer (the order the button cycles through). */
enum class VizMode(val label: Int) {
    VINYL(R.string.viz_vinyl), RING(R.string.viz_ring), BARS(R.string.viz_bars),
    WAVES(R.string.viz_waves), ZIGZAG(R.string.viz_zigzag), PULSE(R.string.viz_pulse),
}

private val rainbow = listOf(
    Color(0xFFFF3B3B), Color(0xFFFF9F1C), Color(0xFFFFE53B), Color(0xFF3BFF6B),
    Color(0xFF00E5FF), Color(0xFF3B6BFF), Color(0xFF9B5CFF), Color(0xFFFF3BD5), Color(0xFFFF3B3B),
)

private fun hue(t: Float, alpha: Float = 1f): Color {
    val c = Color.hsv(((t % 1f + 1f) % 1f) * 360f, 0.85f, 1f)
    return c.copy(alpha = alpha)
}

/** Smoothed values kept between frames: rise fast, fall slowly. */
private class VizState {
    val bands = FloatArray(AudioTap.BANDS)
    val peaks = FloatArray(AudioTap.BANDS)
    val history = ArrayDeque<FloatArray>()
    var wave = FloatArray(AudioTap.WAVE)
    var bass = 0f
    var bassAvg = 0f
    var beat = 0f
    var angle = 0f
    var hueShift = 0f
    var lastNanos = 0L
}

/**
 * Coloured layers that move with the music (for audio files). Reads [tap] every frame;
 * when paused everything slowly settles.
 */
@Composable
fun MusicVisualizer(tap: AudioTap, mode: VizMode, playing: Boolean, art: ImageBitmap?, modifier: Modifier = Modifier) {
    val st = remember { VizState() }
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { while (true) withFrameNanos { frame = it } }

    Canvas(modifier) {
        val now = frame
        val dt = if (st.lastNanos == 0L) 0.016f else ((now - st.lastNanos) / 1e9f).coerceIn(0f, 0.1f)
        st.lastNanos = now
        // Fresh sound data (else everything falls back to rest).
        val fresh = playing && System.nanoTime() - tap.updatedAt < 300_000_000L
        val spec = if (fresh) tap.spectrum else null
        for (i in st.bands.indices) {
            val target = spec?.getOrNull(i) ?: 0f
            st.bands[i] = if (target > st.bands[i]) st.bands[i] + (target - st.bands[i]) * 0.6f else st.bands[i] * (1f - 3.2f * dt)
            st.peaks[i] = max(st.bands[i], st.peaks[i] - 0.45f * dt)
        }
        st.wave = if (fresh) tap.wave else st.wave.map { it * (1f - 4f * dt) }.toFloatArray()
        val bass = (st.bands[0] + st.bands[1] + st.bands[2] + st.bands[3] + st.bands[4]) / 5f
        st.bassAvg += (bass - st.bassAvg) * 0.05f
        if (bass > st.bassAvg * 1.18f && bass > 0.35f) st.beat = 1f
        st.beat = max(0f, st.beat - 2.8f * dt)
        st.bass = bass
        if (playing) st.angle = (st.angle + 200f * dt) % 360f // 33⅓ turns a minute
        st.hueShift = (st.hueShift + dt * (0.03f + bass * 0.12f)) % 1f
        st.history.addFirst(st.bands.copyOf())
        while (st.history.size > 6) st.history.removeLast()

        background(st)
        when (mode) {
            VizMode.VINYL -> vinyl(st, art)
            VizMode.RING -> ring(st)
            VizMode.BARS -> bars(st)
            VizMode.WAVES -> waves(st, now)
            VizMode.ZIGZAG -> zigzag(st)
            VizMode.PULSE -> pulse(st, now)
        }
    }
}

// ---------------------------------------------------------------- shared

private fun DrawScope.background(st: VizState) {
    drawRect(Color(0xFF0D0820))
    drawCircle(
        Brush.radialGradient(
            listOf(hue(st.hueShift + 0.75f, 0.25f + st.bass * 0.35f + st.beat * 0.15f), Color.Transparent),
            center = Offset(size.width / 2, size.height * 0.95f), radius = max(size.width, size.height) * 0.8f,
        ),
        radius = max(size.width, size.height),
        center = Offset(size.width / 2, size.height * 0.95f),
    )
}

/** Neon stroke: a few wider, fainter strokes under the sharp one. */
private fun DrawScope.glowCircle(brush: Brush, radius: Float, width: Float, center: Offset = this.center, strength: Float = 1f) {
    for (k in 3 downTo 1) drawCircle(brush, radius, center, alpha = 0.10f * strength, style = Stroke(width * (1 + k * 1.6f)))
    drawCircle(brush, radius, center, style = Stroke(width))
}

// ---------------------------------------------------------------- styles

/** A record turning on a rainbow neon ring, bars around it, the needle on top. */
private fun DrawScope.vinyl(st: VizState, art: ImageBitmap?) {
    val r = min(size.width, size.height) * 0.34f
    val c = center
    val sweep = Brush.sweepGradient(rainbow, c)
    val pulse = 1f + st.bass * 0.05f + st.beat * 0.04f

    // bars around the ring (mirrored)
    val n = AudioTap.BANDS
    rotate(st.angle * 0.15f, c) {
        for (i in 0 until n * 2) {
            val v = st.bands[if (i < n) i else 2 * n - 1 - i]
            val a = (i / (n * 2f)) * 2 * PI.toFloat() - PI.toFloat() / 2
            val r0 = r * 1.16f * pulse
            val len = r * 0.05f + v * r * 0.42f
            drawLine(
                hue(i / (n * 2f) + st.hueShift, 0.9f),
                Offset(c.x + cos(a) * r0, c.y + sin(a) * r0),
                Offset(c.x + cos(a) * (r0 + len), c.y + sin(a) * (r0 + len)),
                strokeWidth = r * 0.028f, cap = StrokeCap.Round,
            )
        }
    }
    // outer soft band and the neon ring
    drawCircle(Brush.sweepGradient(rainbow.map { it.copy(alpha = 0.28f) }, c), r * 1.09f * pulse, c, style = Stroke(r * 0.11f))
    glowCircle(sweep, r * 1.035f * pulse, r * 0.022f, c, 1f + st.beat)

    // the record
    drawCircle(Color(0xFF0A0A0E), r, c)
    for (k in 0 until 26) drawCircle(Color.White.copy(alpha = 0.035f), r * (0.44f + k * 0.0215f), c, style = Stroke(1.2f))
    rotate(st.angle, c) {
        // two light reflections that turn with the record
        drawArc(Color.White.copy(alpha = 0.06f), 20f, 34f, true, Offset(c.x - r, c.y - r), Size(r * 2, r * 2))
        drawArc(Color.White.copy(alpha = 0.06f), 200f, 34f, true, Offset(c.x - r, c.y - r), Size(r * 2, r * 2))
        // label: cover picture or a coloured centre
        val lr = r * 0.40f
        drawCircle(Color(0xFF15111C), lr * 1.08f, c)
        if (art != null) {
            clipPath(Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, lr)) }) {
                val s = (lr * 2).toInt()
                drawImage(art, dstOffset = IntOffset((c.x - lr).toInt(), (c.y - lr).toInt()), dstSize = IntSize(s, s))
            }
        } else {
            drawCircle(Brush.radialGradient(listOf(Color(0xFF2A1F3A), Color(0xFF171222)), c, lr), lr, c)
            // simple music note
            val w = lr * 0.18f
            drawLine(Color.White, Offset(c.x - lr * 0.05f, c.y - lr * 0.35f), Offset(c.x - lr * 0.05f, c.y + lr * 0.2f), w * 0.5f)
            drawLine(Color.White, Offset(c.x - lr * 0.05f, c.y - lr * 0.35f), Offset(c.x + lr * 0.3f, c.y - lr * 0.2f), w * 0.5f, cap = StrokeCap.Round)
            drawCircle(Color.White, w, Offset(c.x - lr * 0.05f - w * 0.8f, c.y + lr * 0.22f))
        }
    }
    drawCircle(Color.Black, r * 0.025f, c)

    // the needle (moves a little with the beat)
    val pivot = Offset(c.x + r * 1.0f, c.y - r * 0.95f)
    val tip = Offset(c.x + r * 0.55f + st.beat * r * 0.015f, c.y - r * 0.05f)
    drawLine(Color(0xFFD5D2E5), pivot, tip, r * 0.022f, cap = StrokeCap.Round)
    drawCircle(Color(0xFFD5D2E5), r * 0.05f, pivot)
}

/** Circle of bars inside and outside, turning slowly, a heart that beats. */
private fun DrawScope.ring(st: VizState) {
    val r = min(size.width, size.height) * 0.26f
    val c = center
    val n = AudioTap.BANDS
    rotate(st.angle * 0.3f, c) {
        for (i in 0 until n * 2) {
            val v = st.bands[if (i < n) i else 2 * n - 1 - i]
            val a = (i / (n * 2f)) * 2 * PI.toFloat()
            val col = hue(i / (n * 2f) + st.hueShift)
            val out = r + v * r * 0.9f
            val inn = r - v * r * 0.45f
            drawLine(col, Offset(c.x + cos(a) * r, c.y + sin(a) * r), Offset(c.x + cos(a) * out, c.y + sin(a) * out), r * 0.045f, cap = StrokeCap.Round)
            drawLine(col.copy(alpha = 0.5f), Offset(c.x + cos(a) * r, c.y + sin(a) * r), Offset(c.x + cos(a) * inn, c.y + sin(a) * inn), r * 0.03f, cap = StrokeCap.Round)
        }
    }
    val heart = r * (0.35f + st.bass * 0.25f + st.beat * 0.12f)
    drawCircle(Brush.radialGradient(listOf(hue(st.hueShift + 0.5f), hue(st.hueShift + 0.8f, 0f)), c, heart * 1.6f), heart * 1.6f, c)
    glowCircle(Brush.sweepGradient(rainbow, c), r, r * 0.02f, c)
}

/** Classic equalizer bars with falling caps and a reflection. */
private fun DrawScope.bars(st: VizState) {
    val n = AudioTap.BANDS
    val gap = size.width * 0.004f
    val bw = (size.width * 0.92f - gap * (n - 1)) / n
    val x0 = size.width * 0.04f
    val base = size.height * 0.68f
    val maxH = size.height * 0.5f
    val brush = Brush.verticalGradient(listOf(Color(0xFFFF3BD5), Color(0xFF9B5CFF), Color(0xFF00E5FF)), base - maxH, base)
    for (i in 0 until n) {
        val h = st.bands[i] * maxH + 4f
        val x = x0 + i * (bw + gap)
        drawRect(brush, Offset(x, base - h), Size(bw, h))
        drawRect(brush, Offset(x, base + gap * 2), Size(bw, h * 0.35f), alpha = 0.18f)
        val py = base - st.peaks[i] * maxH - 10f
        drawRect(hue(i / n.toFloat() + st.hueShift), Offset(x, py), Size(bw, 5f))
    }
}

/** Several coloured waves made from the sound itself, on top of each other. */
private fun DrawScope.waves(st: VizState, now: Long) {
    val layers = 4
    val t = now / 1e9f
    for (l in 0 until layers) {
        val cy = size.height * (0.38f + l * 0.08f)
        val amp = size.height * (0.10f + st.bass * 0.18f) * (1f - l * 0.15f)
        val p = Path()
        val w = st.wave
        val step = size.width / (w.size - 1)
        for (i in w.indices) {
            val s = w[(i + l * 23) % w.size]
            val y = cy + s * amp * 2.2f + sin(i * 0.05f + t * (1.3f + l * 0.4f) + l) * amp * 0.25f
            if (i == 0) p.moveTo(0f, y) else p.lineTo(i * step, y)
        }
        val col = hue(st.hueShift + l * 0.18f)
        val fill = Path().apply { addPath(p); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
        drawPath(fill, Brush.verticalGradient(listOf(col.copy(alpha = 0.18f), Color.Transparent), cy - amp, size.height))
        drawPath(p, col.copy(alpha = 0.25f), style = Stroke(10f, join = StrokeJoin.Round))
        drawPath(p, col, style = Stroke(3.5f, join = StrokeJoin.Round))
    }
}

/** Sharp zigzag lines of the spectrum, mirrored, with fading echoes of the last moments. */
private fun DrawScope.zigzag(st: VizState) {
    val n = AudioTap.BANDS
    val cy = size.height * 0.5f
    val maxH = size.height * 0.32f
    val step = size.width / (n * 2 - 1)
    st.history.forEachIndexed { age, bands ->
        val alpha = 1f - age / 6f
        for (dir in listOf(-1f, 1f)) {
            val p = Path()
            for (i in 0 until n * 2) {
                val v = bands[if (i < n) n - 1 - i else i - n]
                // every other point flips: the zigzag
                val y = cy + dir * (v * maxH * (if (i % 2 == 0) 1f else 0.35f) + 4f)
                if (i == 0) p.moveTo(0f, y) else p.lineTo(i * step, y)
            }
            val col = hue(st.hueShift + age * 0.07f + if (dir > 0) 0.5f else 0f, alpha)
            drawPath(p, col.copy(alpha = alpha * 0.25f), style = Stroke(9f, join = StrokeJoin.Miter))
            drawPath(p, col, style = Stroke(if (age == 0) 3.5f else 2f, join = StrokeJoin.Miter))
        }
    }
    drawLine(Color.White.copy(alpha = 0.15f), Offset(0f, cy), Offset(size.width, cy), 1f)
}

/** Rings that grow out of the centre on each beat, coloured by the music. */
private fun DrawScope.pulse(st: VizState, now: Long) {
    val c = center
    val maxR = max(size.width, size.height) * 0.6f
    val t = now / 1e9f
    for (k in 0 until 9) {
        val phase = ((t * (0.18f + st.bass * 0.25f) + k / 9f) % 1f)
        val r = phase * maxR
        val band = st.bands[(k * 5) % AudioTap.BANDS]
        drawCircle(hue(st.hueShift + k / 9f, (1f - phase) * (0.35f + band * 0.65f)), r, c, style = Stroke(4f + band * 22f))
    }
    val core = min(size.width, size.height) * (0.08f + st.bass * 0.10f + st.beat * 0.05f)
    drawCircle(Brush.radialGradient(listOf(Color.White, hue(st.hueShift + 0.6f), Color.Transparent), c, core * 2.2f), core * 2.2f, c)
}
