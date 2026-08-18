/*
 * Copyright (C) 2023 Kevin Buzeau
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
package com.buzbuz.smartautoclicker.core.common.overlays.menu.implementation.common

import android.graphics.Point
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View

/**
 * Turns the drag of the move menu item into positions for the menu window.
 *
 * The position it starts from is handed in rather than read back off a view: the
 * view the menu is built from is not necessarily the one the window holds, so
 * reaching for its layout params used to find something that was not the window's
 * and throw from inside a touch listener -- which takes the service down and the
 * menu with it.
 */
internal class OverlayMenuMoveTouchEventHandler(
    private val onMenuMoved: (Point) -> Unit,
) {

    /** The initial position of the overlay menu when pressing the move menu item. */
    private var moveInitialViewPosition: Point = Point(0, 0)
    /** The initial position of the touch event that as initiated the move of the overlay menu. */
    private var moveInitialTouchPosition: Point = Point(0, 0)

    /**
     * @param feedbackView the view the haptic feedback is played on.
     * @param menuPosition where the menu window currently is.
     */
    fun onTouchEvent(feedbackView: View, menuPosition: Point, event: MotionEvent): Boolean =
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                feedbackView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onDownEvent(menuPosition, event)
                true
            }

            MotionEvent.ACTION_MOVE -> {
                onMoveEvent(event)
                true
            }

            else -> false
        }

    private fun onDownEvent(menuPosition: Point, event: MotionEvent) {
        moveInitialViewPosition = Point(menuPosition)
        moveInitialTouchPosition = Point(event.rawX.toInt(), event.rawY.toInt())
    }

    private fun onMoveEvent(event: MotionEvent) {
        onMenuMoved(
            Point(
                moveInitialViewPosition.x + (event.rawX.toInt() - moveInitialTouchPosition.x),
                moveInitialViewPosition.y + (event.rawY.toInt() - moveInitialTouchPosition.y),
            )
        )
    }
}