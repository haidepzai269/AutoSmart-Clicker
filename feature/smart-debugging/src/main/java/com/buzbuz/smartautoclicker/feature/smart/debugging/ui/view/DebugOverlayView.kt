package com.buzbuz.smartautoclicker.feature.smart.debugging.ui.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Point
import android.graphics.Rect
import android.os.SystemClock
import android.view.View

import androidx.annotation.MainThread
import androidx.core.content.ContextCompat

import com.buzbuz.smartautoclicker.feature.smart.debugging.R
import com.buzbuz.smartautoclicker.feature.smart.debugging.ui.dialog.live.uistate.ImageConditionResultUiState

/**
 * Displays a rectangle at the selected position to represents the detection.
 *
 * Also marks the pixels each gesture was aimed at. Those are two different questions -- where a condition was *found*,
 * and where the action was told to press -- and they answer to different pixels as soon as a random zone, a click
 * offset or the position jitter is involved. The marks describe what was handed to the injection path at enqueue time,
 * so a gesture the device then drops still leaves one.
 *
 * Gesture pixels need no translation: this view is fullscreen and its (0,0) is the display's (0,0).
 *
 * @param context the Android context.
 */
class DebugOverlayView(context: Context) : View(context) {

    private val strokeWidthPx = resources.getDimension(R.dimen.debug_overlay_stroke_width)

    private val positiveResultPaint = Paint().apply {
        color = ContextCompat.getColor(context, R.color.debug_overlay_positive)
        style = Paint.Style.STROKE
        strokeWidth = strokeWidthPx
        isAntiAlias = true
    }
    private val negativeResultPaint = Paint().apply {
        color = ContextCompat.getColor(context, R.color.debug_overlay_negative)
        style = Paint.Style.STROKE
        strokeWidth = strokeWidthPx
        isAntiAlias = true
    }

    private val pressPaint = Paint().apply {
        color = ContextCompat.getColor(context, R.color.debug_overlay_gesture_press)
        style = Paint.Style.FILL
        isAntiAlias = true
    }
    private val releasePaint = Paint().apply {
        color = ContextCompat.getColor(context, R.color.debug_overlay_gesture_release)
        style = Paint.Style.STROKE
        strokeWidth = strokeWidthPx
        isAntiAlias = true
    }
    private val travelPaint = Paint().apply {
        color = ContextCompat.getColor(context, R.color.debug_overlay_gesture_release)
        style = Paint.Style.STROKE
        strokeWidth = strokeWidthPx / 2f
        isAntiAlias = true
    }

    /**
     * The opacity each paint was defined with.
     *
     * Fading multiplies these rather than overwriting them, so a colour resource given an alpha below full keeps it.
     */
    private val pressBaseAlpha = Color.alpha(pressPaint.color)
    private val releaseBaseAlpha = Color.alpha(releasePaint.color)
    private val travelBaseAlpha = Color.alpha(travelPaint.color)

    /** The margin between the actual condition position and the displayed borders. */
    private val conditionBordersMargin = resources.getDimensionPixelSize(R.dimen.debug_overlay_condition_margin)

    private val markerRadiusPx = resources.getDimension(R.dimen.debug_overlay_gesture_marker_radius)

    private val results: MutableList<ImageConditionResultUiState> = mutableListOf()
    private val displayedResults: MutableList<ConditionMarker> = mutableListOf()

    /**
     * One entry per gesture, oldest first, each fading out on its own schedule.
     *
     * Per gesture rather than per point, so a swipe's two ends stay a pair and can be drawn as one thing. Main thread
     * only, like every other field here: it is mutated while drawing reads it.
     */
    private val gestureMarkers: ArrayDeque<GestureMarker> = ArrayDeque()

    @MainThread
    fun setResults(newResults: List<ImageConditionResultUiState>) {
        updateResults(newResults)
        invalidate()
    }

    /**
     * Mark where a gesture was aimed: one point for a press, two for a press and a release.
     *
     * Main thread only. It mutates the marker list that [onDraw] iterates, and there is no benefit to allowing
     * otherwise -- the only caller is a lifecycle-scoped collect, which is already there.
     */
    @MainThread
    fun addGesturePoints(points: List<Point>) {
        if (points.isEmpty()) return
        // Nothing draws a detached view, so the marker would only ever expire unseen.
        if (!isAttachedToWindow) return

        gestureMarkers.addLast(GestureMarker(points, SystemClock.uptimeMillis()))
        // Bounded: a spam lane enqueues gestures faster than they fade, and an unbounded list would grow for as long
        // as the scenario runs while the oldest entries are invisible anyway.
        while (gestureMarkers.size > MAX_GESTURE_MARKERS) gestureMarkers.removeFirst()

        invalidate()
    }

    @MainThread
    fun clear() {
        updateResults(emptyList())
        gestureMarkers.clear()
        invalidate()
    }

    /**
     * A rotation moves every pixel, and the markers hold display coordinates from before it.
     *
     * Dropped rather than remapped: they describe presses that happened against the old screen, and the honest answer
     * after a rotation is to show nothing until the next gesture.
     */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        updateResults(results)
        gestureMarkers.clear()
        super.onSizeChanged(w, h, oldw, oldh)
    }

    /** A detached view is never drawn again, so anything still scheduled on it is work nobody can see. */
    override fun onDetachedFromWindow() {
        gestureMarkers.clear()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        displayedResults.forEach { (paint, coordinates) ->
            canvas.drawRect(coordinates, paint)
        }

        drawGestureMarkers(canvas)
    }

    /**
     * Draws every live marker and asks for another frame while any remain.
     *
     * One clock -- the frame clock -- rather than an animator per marker: markers arrive as fast as the scenario
     * injects gestures, and N animators each invalidating a fullscreen overlay is N times the work for one repaint.
     *
     * Reading elapsed time rather than being driven by a ValueAnimator is also what makes this survive an animator
     * duration scale of zero. That is a developer option, battery saver sets it, and it is the default on several
     * emulator images -- an animator-driven fade would finish before the first frame and never be seen at all.
     */
    private fun drawGestureMarkers(canvas: Canvas) {
        if (gestureMarkers.isEmpty()) return

        val now = SystemClock.uptimeMillis()
        while (gestureMarkers.isNotEmpty() && gestureMarkers.first().isExpired(now)) {
            gestureMarkers.removeFirst()
        }

        gestureMarkers.forEach { marker -> marker.draw(canvas, now) }

        if (gestureMarkers.isNotEmpty()) postInvalidateOnAnimation()
    }

    private fun updateResults(newResults: List<ImageConditionResultUiState>) {
        if (results != newResults) {
            results.clear()
            results.addAll(newResults)
        }
        displayedResults.clear()

        // No condition matched ? Nothing to display
        if (results.isEmpty()) {
            return
        }

        results.forEach { result -> displayedResults.add(result.toDisplayResult()) }
    }

    private fun ImageConditionResultUiState.toDisplayResult(): ConditionMarker = ConditionMarker(
        if (positive) positiveResultPaint else negativeResultPaint,
        Rect(
            coordinates.left - conditionBordersMargin,
            coordinates.top - conditionBordersMargin,
            coordinates.right + conditionBordersMargin,
            coordinates.bottom + conditionBordersMargin,
        )
    )

    /**
     * One gesture's marks.
     *
     * Press and release are drawn differently, and joined by a line, because "where did it press" and "where did it
     * let go" are the two things a swipe has to answer. Two identical dots answer neither, and leave a lone click
     * indistinguishable from a swipe end whose partner has already faded.
     */
    private inner class GestureMarker(points: List<Point>, private val startedAtMs: Long) {

        private val press: Point = points.first()
        private val release: Point? = points.getOrNull(1)?.takeIf { it != press }

        fun isExpired(nowMs: Long): Boolean = nowMs - startedAtMs >= GESTURE_MARKER_FADE_DURATION_MS

        fun draw(canvas: Canvas, nowMs: Long) {
            val remaining = (GESTURE_MARKER_FADE_DURATION_MS - (nowMs - startedAtMs))
                .coerceIn(0L, GESTURE_MARKER_FADE_DURATION_MS)
            val fade = remaining.toFloat() / GESTURE_MARKER_FADE_DURATION_MS

            release?.let { end ->
                travelPaint.alpha = (travelBaseAlpha * fade).toInt()
                canvas.drawLine(
                    press.x.toFloat(), press.y.toFloat(),
                    end.x.toFloat(), end.y.toFloat(),
                    travelPaint,
                )

                releasePaint.alpha = (releaseBaseAlpha * fade).toInt()
                canvas.drawCircle(end.x.toFloat(), end.y.toFloat(), markerRadiusPx, releasePaint)
            }

            // Filled, and drawn last so it stays readable where a short swipe overlaps its own ends.
            pressPaint.alpha = (pressBaseAlpha * fade).toInt()
            canvas.drawCircle(press.x.toFloat(), press.y.toFloat(), markerRadiusPx * PRESS_RADIUS_RATIO, pressPaint)
        }
    }
}

/** Named rather than a Pair, so [DebugOverlayView.onDraw] destructures something that says what it is. */
private data class ConditionMarker(val paint: Paint, val bounds: Rect)

/**
 * How long a gesture marker stays visible.
 *
 * About a second: long enough to catch out of the corner of the eye while watching the app being driven, short enough
 * that two presses in a row do not blur into one blob.
 */
private const val GESTURE_MARKER_FADE_DURATION_MS = 1000L

/**
 * Gestures marked at once.
 *
 * A spam lane injects faster than a marker fades, so this is what stops the list from tracking the whole run. Eight
 * covers a multi-track Event's burst; older than that and the fade has taken it below reading anyway.
 */
private const val MAX_GESTURE_MARKERS = 8

/** The press dot is smaller than the release ring so that the two read as different marks, not different sizes. */
private const val PRESS_RADIUS_RATIO = 0.6f
