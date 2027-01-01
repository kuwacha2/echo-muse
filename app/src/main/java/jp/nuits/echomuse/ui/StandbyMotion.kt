package jp.nuits.echomuse.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.os.SystemClock
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

internal data class Vec2(val x: Float, val y: Float) {
    companion object {
        val ZERO = Vec2(0f, 0f)
    }
}

internal data class AvatarPose(val tx: Float, val ty: Float, val rotation: Float)

internal data class RectBox(val left: Float, val top: Float, val width: Float, val height: Float)

internal data class FloatPath(
    val start: Vec2,
    val c1: Vec2,
    val c2: Vec2,
    val end: Vec2,
    val swayAmpX: Float,
    val swayAmpY: Float,
    val swayFreqX: Float,
    val swayFreqY: Float,
    val swayPhase: Float,
    val tiltAmpDeg: Float,
    val tiltCycles: Float,
    val tiltPhase: Float,
    val durationMs: Long,
) {
    fun sample(t: Float): AvatarPose {
        if (t <= 0f) return AvatarPose(start.x, start.y, 0f)
        if (t >= 1f) return AvatarPose(end.x, end.y, 0f)
        val u = StandbyMotionMath.easeInOut(t)
        val pos = StandbyMotionMath.cubicBezier(start, c1, c2, end, u)
        val env = sin(t * PI).toFloat()
        val twoPiT = (t * 2.0 * PI).toFloat()
        val rawTx = pos.x + swayAmpX * sin(twoPiT * swayFreqX + swayPhase) * env
        val rawTy = pos.y + swayAmpY * sin(twoPiT * swayFreqY + swayPhase) * env
        val tx = rawTx.coerceIn(StandbyMotionMath.MIN_TX, StandbyMotionMath.MAX_TX)
        val ty = rawTy.coerceIn(StandbyMotionMath.MIN_TY, StandbyMotionMath.MAX_TY)
        val rot = (tiltAmpDeg * sin(twoPiT * tiltCycles + tiltPhase) * env)
            .coerceIn(-StandbyMotionMath.MAX_TILT_DEG, StandbyMotionMath.MAX_TILT_DEG)
        return AvatarPose(tx, ty, rot)
    }
}

internal object StandbyMotionMath {
    /** Fixed Echo Show 5 panel dimensions. */
    const val PANEL_WIDTH = 960f
    const val PANEL_HEIGHT = 480f

    /** Half of the fixed 960px-wide Echo Show panel. */
    const val HALF_WIDTH = 480f

    /** Avatar group resting box (ring + portrait + percent label) in panel coordinates. */
    const val AVATAR_GROUP_LEFT = 330f
    const val AVATAR_GROUP_TOP = 34f
    const val AVATAR_GROUP_WIDTH = 140f
    const val AVATAR_GROUP_HEIGHT = 156f
    const val AVATAR_RING_CENTER_OFFSET_X = 70f
    const val AVATAR_RING_CENTER_OFFSET_Y = 70f

    const val SCREEN_MARGIN = 8f
    const val MIN_TX = SCREEN_MARGIN - AVATAR_GROUP_LEFT
    const val MAX_TX = (PANEL_WIDTH - AVATAR_GROUP_WIDTH - SCREEN_MARGIN) - AVATAR_GROUP_LEFT
    const val MIN_TY = SCREEN_MARGIN - AVATAR_GROUP_TOP
    const val MAX_TY = (PANEL_HEIGHT - AVATAR_GROUP_HEIGHT - SCREEN_MARGIN) - AVATAR_GROUP_TOP

    const val MIN_DURATION_MS = 6_000L
    const val MAX_DURATION_MS = 10_000L
    const val MAX_TILT_DEG = 3f

    /** Box dodge settings: max ~3.5% of box width (~15px for a 432px panel). */
    const val BOX_DODGE_MAX_WIDTH_RATIO = 0.035f
    const val BOX_DODGE_REACH_PX = 150f
    private const val BOX_DODGE_SOFTENING_PX = 24f
    private const val BOX_DODGE_EDGE_FADE = 0.12f

    fun easeInOut(t: Float): Float {
        val u = t.coerceIn(0f, 1f)
        return u * u * (3f - 2f * u)
    }

    fun cubicBezier(p0: Vec2, p1: Vec2, p2: Vec2, p3: Vec2, t: Float): Vec2 {
        val u = 1f - t
        val u2 = u * u
        val t2 = t * t
        val b0 = u2 * u
        val b1 = 3f * u2 * t
        val b2 = 3f * u * t2
        val b3 = t2 * t
        return Vec2(
            b0 * p0.x + b1 * p1.x + b2 * p2.x + b3 * p3.x,
            b0 * p0.y + b1 * p1.y + b2 * p2.y + b3 * p3.y,
        )
    }

    fun generatePath(toSwapped: Boolean, random: Random = Random.Default): FloatPath {
        val start = Vec2(if (toSwapped) 0f else HALF_WIDTH, 0f)
        val end = Vec2(if (toSwapped) HALF_WIDTH else 0f, 0f)
        val dir = if (toSwapped) 1f else -1f

        val c1 = Vec2(
            (start.x + dir * random.range(80f, 220f)).coerceIn(MIN_TX, MAX_TX),
            random.range(-20f, 230f).coerceIn(MIN_TY, MAX_TY),
        )
        val c2 = Vec2(
            (start.x + dir * random.range(260f, 400f)).coerceIn(MIN_TX, MAX_TX),
            random.range(-20f, 230f).coerceIn(MIN_TY, MAX_TY),
        )
        val signX = if (random.nextBoolean()) 1f else -1f
        val signY = if (random.nextBoolean()) 1f else -1f

        return FloatPath(
            start = start,
            c1 = c1,
            c2 = c2,
            end = end,
            swayAmpX = signX * random.range(10f, 28f),
            swayAmpY = signY * random.range(12f, 36f),
            swayFreqX = random.range(1.2f, 2.4f),
            swayFreqY = random.range(1.5f, 3.0f),
            swayPhase = random.range(0f, (2.0 * PI).toFloat()),
            tiltAmpDeg = random.range(1.5f, MAX_TILT_DEG),
            tiltCycles = random.range(1.5f, 3.0f),
            tiltPhase = random.range(0f, (2.0 * PI).toFloat()),
            durationMs = random.nextLong(MIN_DURATION_MS, MAX_DURATION_MS + 1L),
        )
    }

    fun avatarCenter(pose: AvatarPose): Vec2 = Vec2(
        AVATAR_GROUP_LEFT + pose.tx + AVATAR_RING_CENTER_OFFSET_X,
        AVATAR_GROUP_TOP + pose.ty + AVATAR_RING_CENTER_OFFSET_Y,
    )

    fun fadeEnvelope(t: Float, edge: Float = BOX_DODGE_EDGE_FADE): Float {
        if (t <= 0f || t >= 1f) return 0f
        val ramp = minOf(t / edge, (1f - t) / edge).coerceIn(0f, 1f)
        return ramp * ramp * (3f - 2f * ramp)
    }

    fun boxDodgeOffset(avatarCenter: Vec2, box: RectBox, progress: Float): Vec2 {
        val env = fadeEnvelope(progress)
        if (env == 0f) return Vec2.ZERO

        val closestX = avatarCenter.x.coerceIn(box.left, box.left + box.width)
        val closestY = avatarCenter.y.coerceIn(box.top, box.top + box.height)
        val edgeDist = hypot(avatarCenter.x - closestX, avatarCenter.y - closestY)
        if (edgeDist >= BOX_DODGE_REACH_PX) return Vec2.ZERO

        val normalized = 1f - (edgeDist / BOX_DODGE_REACH_PX)
        val falloff = normalized * normalized * (3f - 2f * normalized)

        val vx = (box.left + box.width / 2f) - avatarCenter.x
        val vy = (box.top + box.height / 2f) - avatarCenter.y
        val softLen = sqrt(vx * vx + vy * vy + BOX_DODGE_SOFTENING_PX * BOX_DODGE_SOFTENING_PX)
        val maxOffset = box.width * BOX_DODGE_MAX_WIDTH_RATIO
        val mag = maxOffset * falloff * env
        return Vec2((vx / softLen) * mag, (vy / softLen) * mag)
    }

    private fun Random.range(min: Float, max: Float): Float = min + nextFloat() * (max - min)
}

internal data class DodgeBox(
    val view: View,
    val baseLeft: Float,
    val baseTop: Float,
    val width: Float,
    val height: Float,
    val inRightHalf: Boolean,
)

/**
 * Burn-in prevention for the standby dashboard: the left and right halves
 * swap places every 5-10 minutes (random) while the avatar group drifts
 * along a random curved path and gently nudges nearby panels aside, and
 * the whole panel drifts by a few pixels every 30 seconds.
 */
internal class StandbyMotion(
    private val panel: View,
    private val lake: View,
    private val shade: View,
    private val leftHalf: View,
    private val rightHalf: View,
    private val avatarGroup: View,
    private val dodgeBoxes: List<DodgeBox>,
) {
    private var swapped = false
    private var held = false
    private var animating = false
    private var nextWalk = 0L
    private var nextShift = 0L
    private var drift = 0
    private val shifts = listOf(4f to -3f, -3f to 4f, 3f to 3f, -4f to -4f)
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        interpolator = LinearInterpolator()
    }

    fun touch(down: Boolean) {
        held = down
        if (down) {
            if (animator.isRunning) animator.pause()
        } else {
            if (animator.isPaused) animator.resume()
        }
    }

    /** Finish any active swap immediately and snap all views to their resting state. */
    fun finish() {
        cancelAnimatorAndReset()
    }

    fun stop() {
        panel.animate().cancel()
        cancelAnimatorAndReset()
    }

    private fun cancelAnimatorAndReset() {
        animator.removeAllUpdateListeners()
        animator.removeAllListeners()
        if (animator.isStarted) animator.cancel()
        animating = false
        held = false
        nextWalk = 0L
        applyRestState()
    }

    fun tick(active: Boolean, night: Boolean) {
        if (!active) {
            stop()
            return
        }
        if (held || animating || animator.isStarted) return
        val now = SystemClock.uptimeMillis()
        if (nextWalk == 0L) {
            nextWalk = now + Random.nextLong(300_000, 600_001)
            nextShift = now + 30_000
        }
        if (now >= nextWalk) {
            nextWalk = now + Random.nextLong(300_000, 600_001)
            start()
        } else if (now >= nextShift) {
            val (x, y) = shifts[drift]
            drift = (drift + 1) % shifts.size
            panel.animate().translationX(x).translationY(y).setDuration(2000).start()
            nextShift = now + 30_000
        }
    }

    private fun start() {
        swapped = !swapped
        val path = StandbyMotionMath.generatePath(toSwapped = swapped)
        animating = true
        animator.removeAllUpdateListeners()
        animator.removeAllListeners()
        animator.duration = path.durationMs
        animator.addUpdateListener {
            val t = it.animatedFraction
            val ease = StandbyMotionMath.easeInOut(t)
            val x = if (swapped) ease else 1f - ease
            val leftTx = StandbyMotionMath.HALF_WIDTH * x
            val rightTx = -StandbyMotionMath.HALF_WIDTH * x

            lake.translationX = 55f - 110f * x
            shade.alpha = x
            leftHalf.move(leftTx, 0f, 1f, 0f)
            rightHalf.move(rightTx, 0f, 1f, 0f)

            val pose = path.sample(t)
            avatarGroup.move(pose.tx, pose.ty, 1f, pose.rotation)

            val center = StandbyMotionMath.avatarCenter(pose)
            for (box in dodgeBoxes) {
                val halfX = if (box.inRightHalf) StandbyMotionMath.HALF_WIDTH + rightTx else leftTx
                val rect = RectBox(halfX + box.baseLeft, box.baseTop, box.width, box.height)
                val offset = StandbyMotionMath.boxDodgeOffset(center, rect, t)
                box.view.translationX = offset.x
                box.view.translationY = offset.y
            }
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                animating = false
                held = false
                applyRestState()
            }
        })
        animator.start()
    }

    private fun applyRestState() {
        val x = if (swapped) 1f else 0f
        lake.translationX = 55f - 110f * x
        shade.alpha = x
        leftHalf.move(StandbyMotionMath.HALF_WIDTH * x, 0f, 1f, 0f)
        rightHalf.move(-StandbyMotionMath.HALF_WIDTH * x, 0f, 1f, 0f)
        avatarGroup.move(StandbyMotionMath.HALF_WIDTH * x, 0f, 1f, 0f)
        for (box in dodgeBoxes) {
            box.view.translationX = 0f
            box.view.translationY = 0f
        }
    }

    private fun View.move(x: Float, y: Float, scale: Float, angle: Float) {
        translationX = x
        translationY = y
        scaleX = scale
        scaleY = scale
        rotation = angle
    }
}
