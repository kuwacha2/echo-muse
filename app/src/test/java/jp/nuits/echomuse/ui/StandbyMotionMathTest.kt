package jp.nuits.echomuse.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

class StandbyMotionMathTest {
    @Test fun pathEndsAtExactRestingPositionsAndZeroTilt() {
        val random = Random(42)
        for (toSwapped in listOf(true, false)) {
            repeat(20) {
                val path = StandbyMotionMath.generatePath(toSwapped, random)
                val expectedStartX = if (toSwapped) 0f else StandbyMotionMath.HALF_WIDTH
                val expectedEndX = if (toSwapped) StandbyMotionMath.HALF_WIDTH else 0f

                assertEquals(AvatarPose(expectedStartX, 0f, 0f), path.sample(0f))
                assertEquals(AvatarPose(expectedEndX, 0f, 0f), path.sample(1f))
                assertTrue(path.durationMs in StandbyMotionMath.MIN_DURATION_MS..StandbyMotionMath.MAX_DURATION_MS)
            }
        }
    }

    @Test fun pathStaysInsideScreenBoundsAndWithinTiltLimit() {
        val random = Random(1234)
        for (toSwapped in listOf(true, false)) {
            repeat(50) {
                val path = StandbyMotionMath.generatePath(toSwapped, random)
                for (step in 0..100) {
                    val t = step / 100f
                    val pose = path.sample(t)
                    val left = StandbyMotionMath.AVATAR_GROUP_LEFT + pose.tx
                    val top = StandbyMotionMath.AVATAR_GROUP_TOP + pose.ty
                    val right = left + StandbyMotionMath.AVATAR_GROUP_WIDTH
                    val bottom = top + StandbyMotionMath.AVATAR_GROUP_HEIGHT

                    assertTrue("left out of bounds: $left", left >= StandbyMotionMath.SCREEN_MARGIN - 0.001f)
                    assertTrue("top out of bounds: $top", top >= StandbyMotionMath.SCREEN_MARGIN - 0.001f)
                    assertTrue(
                        "right out of bounds: $right",
                        right <= StandbyMotionMath.PANEL_WIDTH - StandbyMotionMath.SCREEN_MARGIN + 0.001f,
                    )
                    assertTrue(
                        "bottom out of bounds: $bottom",
                        bottom <= StandbyMotionMath.PANEL_HEIGHT - StandbyMotionMath.SCREEN_MARGIN + 0.001f,
                    )
                    assertTrue(
                        "tilt exceeds limit: ${pose.rotation}",
                        abs(pose.rotation) <= StandbyMotionMath.MAX_TILT_DEG + 0.001f,
                    )
                }
            }
        }
    }

    @Test fun generatedPathsDifferBetweenSwaps() {
        val random = Random(7)
        val first = StandbyMotionMath.generatePath(toSwapped = true, random = random)
        val second = StandbyMotionMath.generatePath(toSwapped = true, random = random)
        val p1 = first.sample(0.45f)
        val p2 = second.sample(0.45f)
        assertNotEquals(p1, p2)
    }

    @Test fun dodgeOffsetIsZeroAtStartEndAndWhenFarAway() {
        val powerBox = RectBox(504f, 16f, 432f, 132f)
        val nearCenter = Vec2(510f, 110f)

        assertEquals(Vec2.ZERO, StandbyMotionMath.boxDodgeOffset(nearCenter, powerBox, 0f))
        assertEquals(Vec2.ZERO, StandbyMotionMath.boxDodgeOffset(nearCenter, powerBox, 1f))
        assertEquals(Vec2.ZERO, StandbyMotionMath.boxDodgeOffset(Vec2(100f, 400f), powerBox, 0.5f))
    }

    @Test fun dodgeOffsetPushesAwayAndCapsAtSmallFractionOfWidth() {
        val scheduleBox = RectBox(504f, 160f, 432f, 156f)
        val avatarLeftAbove = Vec2(460f, 150f)
        val offset = StandbyMotionMath.boxDodgeOffset(avatarLeftAbove, scheduleBox, 0.5f)

        assertTrue("expected box to move right, got ${offset.x}", offset.x > 0f)
        assertTrue("expected box to move down, got ${offset.y}", offset.y > 0f)

        val mag = hypot(offset.x, offset.y)
        val maxAllowed = scheduleBox.width * StandbyMotionMath.BOX_DODGE_MAX_WIDTH_RATIO
        assertTrue("offset magnitude $mag exceeds max $maxAllowed", mag <= maxAllowed + 0.001f)
    }

    @Test fun dodgeOffsetReturnsFiniteValuesWhenAvatarOverlapsBoxCenter() {
        val box = RectBox(24f, 212f, 432f, 168f)
        val center = Vec2(box.left + box.width / 2f, box.top + box.height / 2f)
        val offset = StandbyMotionMath.boxDodgeOffset(center, box, 0.5f)

        assertTrue(offset.x.isFinite() && offset.y.isFinite())
        assertEquals(0f, offset.x, 0.001f)
        assertEquals(0f, offset.y, 0.001f)
    }

    @Test fun dodgeOffsetReturnsToZeroAcrossRepeatedSwaps() {
        val boxes = listOf(
            RectBox(24f, 212f, 432f, 168f),
            RectBox(504f, 16f, 432f, 132f),
            RectBox(504f, 160f, 432f, 156f),
            RectBox(504f, 328f, 432f, 136f),
        )
        val random = Random(99)
        var swapped = false
        repeat(10) {
            swapped = !swapped
            val path = StandbyMotionMath.generatePath(swapped, random)
            val endPose = path.sample(1f)
            val endCenter = StandbyMotionMath.avatarCenter(endPose)
            for (box in boxes) {
                val endOffset = StandbyMotionMath.boxDodgeOffset(endCenter, box, 1f)
                assertEquals(Vec2.ZERO, endOffset)
            }
        }
    }
}
