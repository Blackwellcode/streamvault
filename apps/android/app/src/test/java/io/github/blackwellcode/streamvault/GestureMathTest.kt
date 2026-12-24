package io.github.blackwellcode.streamvault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.ui.GestureMath
import io.github.blackwellcode.streamvault.ui.GestureSide

class GestureMathTest {

    @Test
    fun shouldHoldSpeedOnlyWhilePlayingBelowDouble() {
        assertTrue(GestureMath.shouldHoldSpeed(true, 1f))
        assertTrue(GestureMath.shouldHoldSpeed(true, 1.5f))
        assertFalse(GestureMath.shouldHoldSpeed(true, 2f))
        assertFalse(GestureMath.shouldHoldSpeed(false, 1f))
    }

    @Test
    fun seekWithinDuration() {
        assertEquals(40_000L, GestureMath.seekTarget(30_000L, 120_000L, 10_000L))
    }

    @Test
    fun seekIsClampedAtEnd() {
        assertEquals(120_000L, GestureMath.seekTarget(115_000L, 120_000L, 10_000L))
    }

    @Test
    fun seekIsClampedAtStart() {
        assertEquals(0L, GestureMath.seekTarget(5_000L, 120_000L, -10_000L))
    }

    @Test
    fun seekWithUnknownDurationIsOnlyClampedBelow() {
        assertEquals(15_000L, GestureMath.seekTarget(5_000L, -1L, 10_000L))
        assertEquals(0L, GestureMath.seekTarget(1_000L, -1L, -5_000L))
    }

    @Test
    fun seekWithZeroDurationIsOnlyClampedBelow() {
        assertEquals(12_000L, GestureMath.seekTarget(2_000L, 0L, 10_000L))
    }

    @Test
    fun dragFractionWithoutMovementIsZero() {
        assertEquals(0f, GestureMath.dragFraction(0f, 1_000f), 0.0001f)
    }

    @Test
    fun dragFractionUpIsPositive() {
        assertEquals(0.5f, GestureMath.dragFraction(-500f, 1_000f), 0.0001f)
    }

    @Test
    fun dragFractionDownIsNegative() {
        assertEquals(-0.25f, GestureMath.dragFraction(250f, 1_000f), 0.0001f)
    }

    @Test
    fun dragFractionIsClamped() {
        assertEquals(1f, GestureMath.dragFraction(-4_000f, 1_000f), 0.0001f)
        assertEquals(-1f, GestureMath.dragFraction(4_000f, 1_000f), 0.0001f)
    }

    @Test
    fun dragFractionIsZeroForZeroHeight() {
        assertEquals(0f, GestureMath.dragFraction(-500f, 0f), 0.0001f)
        assertEquals(0f, GestureMath.dragFraction(-500f, -100f), 0.0001f)
    }

    @Test
    fun adjustLevelMovesWithinBounds() {
        assertEquals(0.6f, GestureMath.adjustLevel(0.5f, 0.1f), 0.0001f)
    }

    @Test
    fun adjustLevelIsClamped() {
        assertEquals(0f, GestureMath.adjustLevel(0.2f, -0.5f), 0.0001f)
        assertEquals(1f, GestureMath.adjustLevel(0.9f, 0.5f), 0.0001f)
    }

    @Test
    fun volumeIndexRundet() {
        assertEquals(4, GestureMath.volumeIndex(0.44f, 10))
        assertEquals(5, GestureMath.volumeIndex(0.46f, 10))
    }

    @Test
    fun volumeIndexIsClamped() {
        assertEquals(0, GestureMath.volumeIndex(-0.5f, 10))
        assertEquals(10, GestureMath.volumeIndex(1.5f, 10))
    }

    @Test
    fun volumeIndexIsZeroForZeroMax() {
        assertEquals(0, GestureMath.volumeIndex(0.7f, 0))
        assertEquals(0, GestureMath.volumeIndex(0.7f, -3))
    }

    @Test
    fun sideOfLeftHalfIsLeft() {
        assertEquals(GestureSide.Left, GestureMath.sideOf(100f, 1_000f))
    }

    @Test
    fun sideOfRightHalfIsRight() {
        assertEquals(GestureSide.Right, GestureMath.sideOf(800f, 1_000f))
    }

    @Test
    fun sideOfExactCenterIsRight() {
        assertEquals(GestureSide.Right, GestureMath.sideOf(500f, 1_000f))
    }

    @Test
    fun accumulateSameSideInWindowAddsUp() {
        assertEquals(30, GestureMath.accumulateSeconds(20, sameSide = true, withinWindow = true))
    }

    @Test
    fun accumulateOtherSideStartsOver() {
        assertEquals(10, GestureMath.accumulateSeconds(20, sameSide = false, withinWindow = true))
    }

    @Test
    fun accumulateOutsideWindowStartsOver() {
        assertEquals(10, GestureMath.accumulateSeconds(20, sameSide = true, withinWindow = false))
    }

    @Test
    fun accumulateUsesCustomStep() {
        assertEquals(35, GestureMath.accumulateSeconds(20, true, true, step = 15))
    }

    // Inner screen 2448×1848, 16:9 video fitted: frame 2448×1377 → filling it requires 1848/1377.
    @Test
    fun fillScaleInnerDisplay() {
        assertEquals(1848f / 1377f, GestureMath.fillScale(2448f, 1848f, 2448f, 1377f), 1e-4f)
    }

    @Test
    fun fillScalePortraitVideoUsesWidth() {
        assertEquals(2f, GestureMath.fillScale(2000f, 1000f, 1000f, 1000f), 1e-4f)
    }

    @Test
    fun fillScaleMatchingVideoIsOne() {
        assertEquals(1f, GestureMath.fillScale(1920f, 1080f, 1920f, 1080f), 1e-6f)
    }

    @Test
    fun fillScaleUnknownSizeIsOne() {
        assertEquals(1f, GestureMath.fillScale(1920f, 1080f, 0f, 0f), 1e-6f)
        assertEquals(1f, GestureMath.fillScale(0f, 1080f, 1920f, 1080f), 1e-6f)
    }

    @Test
    fun zoomScaleBoundsAndMiddle() {
        assertEquals(1f, GestureMath.zoomScale(0f, 1.4f), 1e-6f)
        assertEquals(1.2f, GestureMath.zoomScale(0.5f, 1.4f), 1e-6f)
        assertEquals(1.4f, GestureMath.zoomScale(1f, 1.4f), 1e-6f)
        assertEquals(1.4f, GestureMath.zoomScale(3f, 1.4f), 1e-6f)
        assertEquals(1f, GestureMath.zoomScale(-1f, 1.4f), 1e-6f)
    }

    @Test
    fun pinchOutZoomsContinuously() {
        // 1× · 1.2 = 1.2 of at most 1.4 → halfway there.
        assertEquals(0.5f, GestureMath.zoomAfterPinch(0f, 1.2f, 1.4f), 1e-4f)
    }

    @Test
    fun pinchStaysBetweenFitAndFill() {
        assertEquals(1f, GestureMath.zoomAfterPinch(0.9f, 2f, 1.4f), 1e-6f)
        assertEquals(0f, GestureMath.zoomAfterPinch(0.1f, 0.5f, 1.4f), 1e-6f)
    }

    @Test
    fun pinchInShrinks() {
        // 1.4 · (1.2 / 1.4) = 1.2 → halfway there.
        assertEquals(0.5f, GestureMath.zoomAfterPinch(1f, 1.2f / 1.4f, 1.4f), 1e-4f)
    }

    @Test
    fun pinchWithoutRangeStaysFit() {
        assertEquals(0f, GestureMath.zoomAfterPinch(0f, 1.5f, 1f), 1e-6f)
        assertEquals(0f, GestureMath.zoomAfterPinch(0.5f, 1.5f, 1.005f), 1e-6f)
    }

    @Test
    fun pinchInvalidFactorIsFit() {
        assertEquals(0f, GestureMath.zoomAfterPinch(0.5f, 0f, 1.4f), 1e-6f)
    }
}
