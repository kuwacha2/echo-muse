package jp.nuits.echomuse.ui

import android.animation.ValueAnimator
import android.os.SystemClock
import android.view.View
import kotlin.random.Random

/**
 * Burn-in prevention for the standby dashboard: the left and right halves
 * swap places every 5-10 minutes (random) with a walk animation, and the
 * whole panel drifts by a few pixels every 30 seconds.
 */
internal class StandbyMotion(
    private val panel: View,
    private val lake: View,
    private val shade: View,
    private val leftHalf: View,
    private val rightHalf: View,
) {
    private var swapped = false
    private var held = false
    private var nextWalk = 0L
    private var nextShift = 0L
    private var drift = 0
    private val shifts = listOf(4f to -3f, -3f to 4f, 3f to 3f, -4f to -4f)
    private val animator = ValueAnimator.ofFloat(0f, 1f)

    fun touch(down: Boolean) {
        held = down
        if (down) animator.pause() else animator.resume()
    }

    fun stop() {
        panel.animate().cancel()
        if (animator.isStarted) animator.end()
        held = false
        nextWalk = 0L
    }

    fun tick(active: Boolean, night: Boolean) {
        if (!active) {
            stop()
            return
        }
        if (held || animator.isStarted) return
        val now = SystemClock.uptimeMillis()
        if (nextWalk == 0L) {
            nextWalk = now + Random.nextLong(300_000, 600_001)
            nextShift = now + 30_000
        }
        if (now >= nextWalk) {
            nextWalk = now + Random.nextLong(300_000, 600_001)
            start(night)
        } else if (now >= nextShift) {
            val (x, y) = shifts[drift]
            drift = (drift + 1) % shifts.size
            panel.animate().translationX(x).translationY(y).setDuration(2000).start()
            nextShift = now + 30_000
        }
    }

    private fun start(night: Boolean) {
        swapped = !swapped
        animator.duration = if (night) 4200 else 3200
        animator.removeAllUpdateListeners()
        animator.addUpdateListener {
            val t = it.animatedFraction
            val x = if (swapped) t else 1f - t
            val lift = (minOf(t, 1 - t) * 3.8f).coerceAtMost(1f)
            val hop = if (night) 0f else kotlin.math.sin(t * Math.PI * 6).toFloat() * lift
            lake.translationX = 55 - 110 * x
            shade.alpha = x
            // Halves cross: left content moves +480, right content moves -480.
            leftHalf.move(HALF_WIDTH * x, 26 * lift + 8 * hop, 1 - .08f * lift, 1.2f * hop)
            rightHalf.move(-HALF_WIDTH * x, 26 * lift - 8 * hop, 1 - .08f * lift, -1.2f * hop)
        }
        animator.start()
    }

    private fun View.move(x: Float, y: Float, scale: Float, angle: Float) {
        translationX = x
        translationY = y
        scaleX = scale
        scaleY = scale
        rotation = angle
    }

    private companion object {
        /** Half of the fixed 960px-wide Echo Show panel. */
        const val HALF_WIDTH = 480f
    }
}
