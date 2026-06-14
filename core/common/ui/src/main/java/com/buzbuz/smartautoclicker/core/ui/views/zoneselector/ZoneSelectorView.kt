/*
 * Copyright (C) 2025 Kevin Buzeau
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
package com.buzbuz.smartautoclicker.core.ui.views.zoneselector

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import android.graphics.Rect
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class ZoneDrawingMode { RECTANGLE, ELLIPSE, FREEFORM }

@SuppressLint("ViewConstructor")
class ZoneSelectorView(context: Context) : View(context) {

    var mode: ZoneDrawingMode = ZoneDrawingMode.RECTANGLE
        set(value) {
            field = value
            resetDrawing()
        }

    var onZoneChanged: ((ZoneResult?) -> Unit)? = null

    private val zoneFillPaint = Paint().apply {
        isAntiAlias = true
        style = Paint.Style.FILL
        color = Color.argb(60, 33, 150, 243)
    }

    private val zoneStrokePaint = Paint().apply {
        isAntiAlias = true
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.argb(200, 33, 150, 243)
    }

    private val backgroundPaint = Paint().apply {
        isAntiAlias = true
        style = Paint.Style.FILL
        color = Color.argb(100, 0, 0, 0)
    }

    private val handlePaint = Paint().apply {
        isAntiAlias = true
        style = Paint.Style.FILL
        color = Color.argb(220, 255, 255, 255)
    }

    private val backgroundPath = Path()

    // Rectangle / Ellipse state
    private val zoneRect = RectF()
    private var hasZoneRect = false
    private var dragStartX = 0f
    private var dragStartY = 0f
    private var activeHandle: Handle? = null

    // Freeform state
    private val freeformPoints = mutableListOf<Point>()
    private val freeformPath = Path()
    private var isDrawingFreeform = false

    private val handleRadius = 20f
    private val minZoneSize = 50f

    private enum class Handle { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT, MOVE }

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true
    })

    fun resetDrawing() {
        hasZoneRect = false
        zoneRect.setEmpty()
        freeformPoints.clear()
        freeformPath.reset()
        isDrawingFreeform = false
        activeHandle = null
        onZoneChanged?.invoke(null)
        invalidate()
    }

    fun getZoneResult(): ZoneResult? {
        return when (mode) {
            ZoneDrawingMode.RECTANGLE, ZoneDrawingMode.ELLIPSE -> {
                if (!hasZoneRect || zoneRect.width() < minZoneSize || zoneRect.height() < minZoneSize) null
                else ZoneResult(
                    mode = mode,
                    bounds = Rect(
                        zoneRect.left.toInt(), zoneRect.top.toInt(),
                        zoneRect.right.toInt(), zoneRect.bottom.toInt()
                    ),
                    vertices = emptyList(),
                )
            }
            ZoneDrawingMode.FREEFORM -> {
                if (freeformPoints.size < 3) null
                else {
                    val bounds = computeFreeformBounds()
                    if (bounds.width() < minZoneSize.toInt() || bounds.height() < minZoneSize.toInt()) null
                    else ZoneResult(
                        mode = mode,
                        bounds = bounds,
                        vertices = freeformPoints.toList(),
                    )
                }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        gestureDetector.onTouchEvent(event)
        return when (mode) {
            ZoneDrawingMode.RECTANGLE, ZoneDrawingMode.ELLIPSE -> handleRectTouch(event)
            ZoneDrawingMode.FREEFORM -> handleFreeformTouch(event)
        }
    }

    private fun handleRectTouch(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y

        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                if (hasZoneRect) {
                    activeHandle = findHandle(x, y)
                    if (activeHandle != null) {
                        dragStartX = x
                        dragStartY = y
                        return true
                    }
                }
                // Start new rectangle
                dragStartX = x
                dragStartY = y
                zoneRect.set(x, y, x, y)
                hasZoneRect = true
                activeHandle = Handle.BOTTOM_RIGHT
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!hasZoneRect) return false
                val handle = activeHandle ?: return false
                val dx = x - dragStartX
                val dy = y - dragStartY
                dragStartX = x
                dragStartY = y

                when (handle) {
                    Handle.MOVE -> {
                        val w = zoneRect.width()
                        val h = zoneRect.height()
                        zoneRect.offset(dx, dy)
                        // Keep within bounds
                        if (zoneRect.left < 0) { zoneRect.left = 0f; zoneRect.right = w }
                        if (zoneRect.top < 0) { zoneRect.top = 0f; zoneRect.bottom = h }
                        if (zoneRect.right > width) { zoneRect.right = width.toFloat(); zoneRect.left = zoneRect.right - w }
                        if (zoneRect.bottom > height) { zoneRect.bottom = height.toFloat(); zoneRect.top = zoneRect.bottom - h }
                    }
                    Handle.TOP_LEFT -> {
                        zoneRect.left = min(x, zoneRect.right - minZoneSize)
                        zoneRect.top = min(y, zoneRect.bottom - minZoneSize)
                    }
                    Handle.TOP_RIGHT -> {
                        zoneRect.right = max(x, zoneRect.left + minZoneSize)
                        zoneRect.top = min(y, zoneRect.bottom - minZoneSize)
                    }
                    Handle.BOTTOM_LEFT -> {
                        zoneRect.left = min(x, zoneRect.right - minZoneSize)
                        zoneRect.bottom = max(y, zoneRect.top + minZoneSize)
                    }
                    Handle.BOTTOM_RIGHT -> {
                        zoneRect.right = max(x, zoneRect.left + minZoneSize)
                        zoneRect.bottom = max(y, zoneRect.top + minZoneSize)
                    }
                }
                // Normalize if dragged backwards
                normalizeRect()
                onZoneChanged?.invoke(getZoneResult())
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                activeHandle = null
                normalizeRect()
                onZoneChanged?.invoke(getZoneResult())
                invalidate()
                return true
            }
        }
        return false
    }

    private fun handleFreeformTouch(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                freeformPoints.clear()
                freeformPath.reset()
                isDrawingFreeform = true
                val x = event.x.toInt()
                val y = event.y.toInt()
                freeformPoints.add(Point(x, y))
                freeformPath.moveTo(event.x, event.y)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!isDrawingFreeform) return false
                val x = event.x.toInt()
                val y = event.y.toInt()
                val last = freeformPoints.lastOrNull()
                // Only add point if moved enough (reduce noise)
                if (last == null || abs(x - last.x) > 3 || abs(y - last.y) > 3) {
                    freeformPoints.add(Point(x, y))
                    freeformPath.lineTo(event.x, event.y)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                isDrawingFreeform = false
                if (freeformPoints.size >= 3) {
                    freeformPath.close()
                    onZoneChanged?.invoke(getZoneResult())
                }
                invalidate()
                return true
            }
        }
        return false
    }

    private fun findHandle(x: Float, y: Float): Handle? {
        if (!hasZoneRect) return null
        val r = handleRadius * 2.5f

        if (dist(x, y, zoneRect.left, zoneRect.top) < r) return Handle.TOP_LEFT
        if (dist(x, y, zoneRect.right, zoneRect.top) < r) return Handle.TOP_RIGHT
        if (dist(x, y, zoneRect.left, zoneRect.bottom) < r) return Handle.BOTTOM_LEFT
        if (dist(x, y, zoneRect.right, zoneRect.bottom) < r) return Handle.BOTTOM_RIGHT
        if (zoneRect.contains(x, y)) return Handle.MOVE
        return null
    }

    private fun dist(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val dx = x1 - x2
        val dy = y1 - y2
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }

    private fun normalizeRect() {
        if (zoneRect.left > zoneRect.right) {
            val tmp = zoneRect.left; zoneRect.left = zoneRect.right; zoneRect.right = tmp
        }
        if (zoneRect.top > zoneRect.bottom) {
            val tmp = zoneRect.top; zoneRect.top = zoneRect.bottom; zoneRect.bottom = tmp
        }
        // Clamp to view bounds
        zoneRect.left = max(0f, zoneRect.left)
        zoneRect.top = max(0f, zoneRect.top)
        zoneRect.right = min(width.toFloat(), zoneRect.right)
        zoneRect.bottom = min(height.toFloat(), zoneRect.bottom)
    }

    private fun computeFreeformBounds(): Rect {
        if (freeformPoints.isEmpty()) return Rect()
        var l = Int.MAX_VALUE; var t = Int.MAX_VALUE
        var r = Int.MIN_VALUE; var b = Int.MIN_VALUE
        for (p in freeformPoints) {
            if (p.x < l) l = p.x; if (p.y < t) t = p.y
            if (p.x > r) r = p.x; if (p.y > b) b = p.y
        }
        return Rect(l, t, r, b)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        when (mode) {
            ZoneDrawingMode.RECTANGLE -> drawRectZone(canvas)
            ZoneDrawingMode.ELLIPSE -> drawEllipseZone(canvas)
            ZoneDrawingMode.FREEFORM -> drawFreeformZone(canvas)
        }
    }

    private fun drawRectZone(canvas: Canvas) {
        if (!hasZoneRect) return

        drawBackgroundWithHole(canvas) { path ->
            path.addRect(zoneRect, Path.Direction.CW)
        }

        canvas.drawRect(zoneRect, zoneFillPaint)
        canvas.drawRect(zoneRect, zoneStrokePaint)
        drawHandles(canvas)
    }

    private fun drawEllipseZone(canvas: Canvas) {
        if (!hasZoneRect) return

        drawBackgroundWithHole(canvas) { path ->
            path.addOval(zoneRect, Path.Direction.CW)
        }

        canvas.drawOval(zoneRect, zoneFillPaint)
        canvas.drawOval(zoneRect, zoneStrokePaint)
        drawHandles(canvas)
    }

    private fun drawFreeformZone(canvas: Canvas) {
        if (freeformPoints.size < 2) return

        if (!isDrawingFreeform && freeformPoints.size >= 3) {
            drawBackgroundWithHole(canvas) { path ->
                path.addPath(freeformPath)
            }
        }

        canvas.drawPath(freeformPath, zoneFillPaint)
        canvas.drawPath(freeformPath, zoneStrokePaint)
    }

    private fun drawBackgroundWithHole(canvas: Canvas, addHole: (Path) -> Unit) {
        backgroundPath.reset()
        backgroundPath.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        backgroundPath.fillType = Path.FillType.EVEN_ODD
        addHole(backgroundPath)
        canvas.drawPath(backgroundPath, backgroundPaint)
    }

    private fun drawHandles(canvas: Canvas) {
        if (!hasZoneRect) return
        canvas.drawCircle(zoneRect.left, zoneRect.top, handleRadius, handlePaint)
        canvas.drawCircle(zoneRect.right, zoneRect.top, handleRadius, handlePaint)
        canvas.drawCircle(zoneRect.left, zoneRect.bottom, handleRadius, handlePaint)
        canvas.drawCircle(zoneRect.right, zoneRect.bottom, handleRadius, handlePaint)
    }

    fun setExistingZone(result: ZoneResult) {
        mode = result.mode
        when (result.mode) {
            ZoneDrawingMode.RECTANGLE, ZoneDrawingMode.ELLIPSE -> {
                zoneRect.set(
                    result.bounds.left.toFloat(), result.bounds.top.toFloat(),
                    result.bounds.right.toFloat(), result.bounds.bottom.toFloat()
                )
                hasZoneRect = true
            }
            ZoneDrawingMode.FREEFORM -> {
                freeformPoints.clear()
                freeformPoints.addAll(result.vertices)
                rebuildFreeformPath()
            }
        }
        invalidate()
    }

    private fun rebuildFreeformPath() {
        freeformPath.reset()
        if (freeformPoints.size < 2) return
        freeformPath.moveTo(freeformPoints[0].x.toFloat(), freeformPoints[0].y.toFloat())
        for (i in 1 until freeformPoints.size) {
            freeformPath.lineTo(freeformPoints[i].x.toFloat(), freeformPoints[i].y.toFloat())
        }
        freeformPath.close()
    }
}

data class ZoneResult(
    val mode: ZoneDrawingMode,
    val bounds: Rect,
    val vertices: List<Point>,
)
