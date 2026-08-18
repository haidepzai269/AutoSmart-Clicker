/*
 * Copyright (C) 2026 Kevin Buzeau
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package com.buzbuz.smartautoclicker.core.detection

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import com.buzbuz.smartautoclicker.core.detection.utils.TEST_CONDITION_ID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Detection tests built on generated images rather than screen captures.
 *
 * Every case here is one the matching could not tell apart while it ran on a grayscale copy, or one
 * where correlation alone answers nonsense. They are written against images small enough to reason
 * about by hand, so a failure points at a rule rather than at a screenshot.
 */
@SmallTest
@RunWith(AndroidJUnit4::class)
class ColorDetectionTests {

    private lateinit var testedDetector: ImageDetector

    @Before
    fun setUp() {
        testedDetector = NativeDetector.newInstance()
            ?: throw IllegalStateException("Can't instantiate detector for tests")
        testedDetector.init()
    }

    @After
    fun tearDown() {
        testedDetector.close()
    }

    /**
     * Red and green picked so their grayscale values match: 0.299*255 = 76.2 against 0.587*130 =
     * 76.3. Converted to gray, the two blocks below are the same uniform patch, and the shape they
     * are made of disappears entirely.
     */
    @Test
    fun detection_ColorsWithTheSameGrayLevel_AreNotConfused() {
        val screen = createBitmap(SCREEN_WIDTH, SCREEN_HEIGHT, WHITE) { pixels, width ->
            drawSplitBlock(pixels, width, BLOCK_A_LEFT, BLOCK_TOP, RED, GREEN)
            drawSplitBlock(pixels, width, BLOCK_B_LEFT, BLOCK_TOP, GREEN, RED)
        }
        val condition = createBitmap(BLOCK_SIZE, BLOCK_SIZE, WHITE) { pixels, width ->
            drawSplitBlock(pixels, width, 0, 0, RED, GREEN)
        }

        val result = testedDetector.detect(screen, condition, STRICT_THRESHOLD)

        assertTrue("Condition not detected", result.isDetected)
        assertEquals("Matched the block with the colors swapped",
            BLOCK_A_LEFT + BLOCK_SIZE / 2, result.position.x)
        assertEquals(BLOCK_TOP + BLOCK_SIZE / 2, result.position.y)
    }

    /** Same setup, asking for the other block: it must not answer with the first one either. */
    @Test
    fun detection_ColorsWithTheSameGrayLevel_Swapped_AreNotConfused() {
        val screen = createBitmap(SCREEN_WIDTH, SCREEN_HEIGHT, WHITE) { pixels, width ->
            drawSplitBlock(pixels, width, BLOCK_A_LEFT, BLOCK_TOP, RED, GREEN)
            drawSplitBlock(pixels, width, BLOCK_B_LEFT, BLOCK_TOP, GREEN, RED)
        }
        val condition = createBitmap(BLOCK_SIZE, BLOCK_SIZE, WHITE) { pixels, width ->
            drawSplitBlock(pixels, width, 0, 0, GREEN, RED)
        }

        val result = testedDetector.detect(screen, condition, STRICT_THRESHOLD)

        assertTrue("Condition not detected", result.isDetected)
        assertEquals("Matched the block with the colors swapped",
            BLOCK_B_LEFT + BLOCK_SIZE / 2, result.position.x)
    }

    /**
     * A plain block of colour has no contrast to correlate on: its colour is the whole of its
     * identity. It has to be found where that colour is, and nowhere else.
     */
    @Test
    fun detection_FlatCondition_IsFoundOnItsOwnColor() {
        val screen = createBitmap(SCREEN_WIDTH, SCREEN_HEIGHT, WHITE) { pixels, width ->
            drawBlock(pixels, width, BLOCK_A_LEFT, BLOCK_TOP, RED)
            drawBlock(pixels, width, BLOCK_B_LEFT, BLOCK_TOP, BLUE)
        }
        val condition = createBitmap(BLOCK_SIZE, BLOCK_SIZE, BLUE)

        val result = testedDetector.detect(screen, condition, STRICT_THRESHOLD)

        assertTrue("Flat condition not detected", result.isDetected)
        assertEquals(BLOCK_B_LEFT + BLOCK_SIZE / 2, result.position.x)
        assertEquals(BLOCK_TOP + BLOCK_SIZE / 2, result.position.y)
    }

    /** And a flat condition whose colour is nowhere on the screen must not settle for the nearest. */
    @Test
    fun detection_FlatCondition_IsNotDetected_WhenItsColorIsAbsent() {
        val screen = createBitmap(SCREEN_WIDTH, SCREEN_HEIGHT, WHITE) { pixels, width ->
            drawBlock(pixels, width, BLOCK_A_LEFT, BLOCK_TOP, RED)
            drawBlock(pixels, width, BLOCK_B_LEFT, BLOCK_TOP, BLUE)
        }
        val condition = createBitmap(BLOCK_SIZE, BLOCK_SIZE, DARK_BLUE)

        val result = testedDetector.detect(screen, condition, STRICT_THRESHOLD)

        assertFalse("A clearly different blue was accepted", result.isDetected)
    }

    /**
     * The pixels a mask excludes belong to whatever was behind the shape. They must not decide
     * where the shape is found, nor whether it counts as found.
     */
    @Test
    fun detection_MaskedCondition_IgnoresWhatIsBehindTheShape() {
        val screen = createBitmap(SCREEN_WIDTH, SCREEN_HEIGHT, GRAY) { pixels, width ->
            drawBlock(pixels, width, BLOCK_B_LEFT + INNER_OFFSET, BLOCK_TOP + INNER_OFFSET,
                ORANGE, INNER_SIZE)
        }
        // The shape is the inner square. Everything around it is transparent, and carries a colour
        // that appears nowhere on the screen precisely so that using it would fail the test.
        val condition = createBitmap(BLOCK_SIZE, BLOCK_SIZE, TRANSPARENT_MAGENTA) { pixels, width ->
            drawBlock(pixels, width, INNER_OFFSET, INNER_OFFSET, ORANGE, INNER_SIZE)
        }

        val result = testedDetector.detect(screen, condition, STRICT_THRESHOLD)

        assertTrue("Masked condition not detected", result.isDetected)
        assertEquals(BLOCK_B_LEFT + BLOCK_SIZE / 2, result.position.x)
        assertEquals(BLOCK_TOP + BLOCK_SIZE / 2, result.position.y)
    }

    /** A mask is not a licence to match anything: the shape it keeps still has to be there. */
    @Test
    fun detection_MaskedCondition_IsNotDetected_WhenTheShapeIsAbsent() {
        val screen = createBitmap(SCREEN_WIDTH, SCREEN_HEIGHT, GRAY)
        val condition = createBitmap(BLOCK_SIZE, BLOCK_SIZE, TRANSPARENT_MAGENTA) { pixels, width ->
            drawBlock(pixels, width, INNER_OFFSET, INNER_OFFSET, ORANGE, INNER_SIZE)
        }

        val result = testedDetector.detect(screen, condition, STRICT_THRESHOLD)

        assertFalse("Masked condition detected on an empty screen", result.isDetected)
    }


    /**
     * The case this whole gate exists for: the same shape, repainted.
     *
     * Both icons carry the same 50 level step in every channel, so the deviations the matching
     * score is built from are identical -- it subtracts each channel's own average before scoring,
     * which is exactly what makes it read a shape rather than a picture. Left to itself it answers
     * that an orange icon is the white one, at any threshold: there is no tighter setting that
     * separates them, because the number it compares is the same number.
     */
    @Test
    fun detection_RepaintedShape_IsAccepted_WhenTheColorGateIsOff() {
        val screen = createBitmap(SCREEN_WIDTH, SCREEN_HEIGHT, GRAY) { pixels, width ->
            drawSplitBlock(pixels, width, BLOCK_A_LEFT, BLOCK_TOP, ORANGE_LIGHT, ORANGE_DARK)
        }
        val condition = createBitmap(BLOCK_SIZE, BLOCK_SIZE, WHITE) { pixels, width ->
            drawSplitBlock(pixels, width, 0, 0, WHITE, LIGHT_GRAY)
        }

        val result = testedDetector.detect(screen, condition, STRICT_THRESHOLD)

        assertTrue("The shape score is meant to be blind to colour, and is not", result.isDetected)
    }

    /** And the same question with the gate on, which is the only thing that changes the answer. */
    @Test
    fun detection_RepaintedShape_IsRejected_WhenTheColorGateIsOn() {
        val screen = createBitmap(SCREEN_WIDTH, SCREEN_HEIGHT, GRAY) { pixels, width ->
            drawSplitBlock(pixels, width, BLOCK_A_LEFT, BLOCK_TOP, ORANGE_LIGHT, ORANGE_DARK)
        }
        val condition = createBitmap(BLOCK_SIZE, BLOCK_SIZE, WHITE) { pixels, width ->
            drawSplitBlock(pixels, width, 0, 0, WHITE, LIGHT_GRAY)
        }

        val result = testedDetector.detect(screen, condition, STRICT_THRESHOLD, DEFAULT_COLOR_TOLERANCE)

        assertFalse("A repainted shape was accepted with the colour gate on", result.isDetected)
    }

    /**
     * A gate that only ever says no is a gate that broke detection.
     *
     * The wanted icon sits behind an unwanted repaint of itself, which is the arrangement that
     * breaks a gate bolted onto a grayscale search: grey cannot tell the two apart, so it proposes
     * the wrong one first and every rejection spends one of the search's limited tries.
     */
    @Test
    fun detection_ColorGate_FindsTheRightColor_PastAWrongOne() {
        val screen = createBitmap(SCREEN_WIDTH, SCREEN_HEIGHT, GRAY) { pixels, width ->
            drawSplitBlock(pixels, width, BLOCK_A_LEFT, BLOCK_TOP, ORANGE_LIGHT, ORANGE_DARK)
            drawSplitBlock(pixels, width, BLOCK_B_LEFT, BLOCK_TOP, WHITE, LIGHT_GRAY)
        }
        val condition = createBitmap(BLOCK_SIZE, BLOCK_SIZE, WHITE) { pixels, width ->
            drawSplitBlock(pixels, width, 0, 0, WHITE, LIGHT_GRAY)
        }

        val result = testedDetector.detect(screen, condition, STRICT_THRESHOLD, DEFAULT_COLOR_TOLERANCE)

        assertTrue("The right colour was on screen and was not found", result.isDetected)
        assertEquals("Matched the repainted copy rather than the wanted one",
            BLOCK_B_LEFT + BLOCK_SIZE / 2, result.position.x)
        assertEquals(BLOCK_TOP + BLOCK_SIZE / 2, result.position.y)
    }

    /** Turning the gate on must not cost anything when the colours already agree. */
    @Test
    fun detection_ColorGate_AcceptsTheSameColor() {
        val screen = createBitmap(SCREEN_WIDTH, SCREEN_HEIGHT, GRAY) { pixels, width ->
            drawSplitBlock(pixels, width, BLOCK_B_LEFT, BLOCK_TOP, WHITE, LIGHT_GRAY)
        }
        val condition = createBitmap(BLOCK_SIZE, BLOCK_SIZE, WHITE) { pixels, width ->
            drawSplitBlock(pixels, width, 0, 0, WHITE, LIGHT_GRAY)
        }

        val result = testedDetector.detect(screen, condition, STRICT_THRESHOLD, DEFAULT_COLOR_TOLERANCE)

        assertTrue("The gate refused the colour it was built from", result.isDetected)
        assertEquals(BLOCK_B_LEFT + BLOCK_SIZE / 2, result.position.x)
    }

    private fun ImageDetector.detect(
        screen: Bitmap,
        condition: Bitmap,
        threshold: Int,
        colorTolerance: Int = COLOR_TOLERANCE_DISABLED,
    ): DetectionResult {
        setScreenBitmap(screen, "")
        val result = detectCondition(
            conditionId = TEST_CONDITION_ID,
            conditionBitmap = condition,
            conditionWidth = condition.width,
            conditionHeight = condition.height,
            detectionArea = Rect(0, 0, screen.width, screen.height),
            threshold = threshold,
            colorTolerance = colorTolerance,
        )
        releaseScreenBitmap(screen)
        return result
    }

    private fun createBitmap(
        width: Int,
        height: Int,
        background: Int,
        draw: (pixels: IntArray, width: Int) -> Unit = { _, _ -> },
    ): Bitmap {
        val pixels = IntArray(width * height) { background }
        draw(pixels, width)

        // setPixels on a premultiplied bitmap would rewrite the colours sitting under a zero alpha,
        // which is exactly the data the mask is there to keep out of the comparison.
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            setPremultiplied(false)
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }

    private fun drawBlock(pixels: IntArray, width: Int, left: Int, top: Int, color: Int, size: Int = BLOCK_SIZE) {
        for (y in top until top + size) {
            for (x in left until left + size) pixels[y * width + x] = color
        }
    }

    private fun drawSplitBlock(pixels: IntArray, width: Int, left: Int, top: Int, leftColor: Int, rightColor: Int) {
        for (y in top until top + BLOCK_SIZE) {
            for (x in left until left + BLOCK_SIZE) {
                pixels[y * width + x] = if (x < left + BLOCK_SIZE / 2) leftColor else rightColor
            }
        }
    }
}

private const val SCREEN_WIDTH = 300
private const val SCREEN_HEIGHT = 200
private const val BLOCK_SIZE = 40
private const val BLOCK_TOP = 80
private const val BLOCK_A_LEFT = 50
private const val BLOCK_B_LEFT = 200
private const val INNER_OFFSET = 10
private const val INNER_SIZE = 20

/** Leaves 10% of error: enough for rounding, not enough for a different colour. */
private const val STRICT_THRESHOLD = 10

private const val WHITE = 0xFFFFFFFF.toInt()
private const val GRAY = 0xFF808080.toInt()
private const val RED = 0xFFFF0000.toInt()
private const val GREEN = 0xFF008200.toInt()
private const val BLUE = 0xFF0000FF.toInt()
private const val DARK_BLUE = 0xFF0000C8.toInt()
private const val ORANGE = 0xFFFFA500.toInt()
private const val TRANSPARENT_MAGENTA = 0x00FF00FF
