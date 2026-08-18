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
package com.buzbuz.smartautoclicker.core.common.overlays.menu.implementation.common

import android.content.Context
import android.util.Log
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.FrameLayout

/**
 * Hosts an overlay whose window allows split touch, and survives the pointer
 * streams that come with it.
 *
 * Split touch is what lets this window receive a tap while another window already
 * holds a contact -- without it, a scenario holding the screen down makes every
 * button here unreachable. The cost is that `ViewGroup` then walks pointer indices
 * that a gesture can invalidate underneath it, and throws `pointerIndex out of
 * range` from inside the framework. Injected contacts make that far more likely
 * than a hand ever would: they appear and disappear on their own schedule, and a
 * daemon watchdog can lift several at once.
 *
 * Dropping the event is the right response. The alternative is the exception
 * reaching the main thread, which takes the whole service down mid-scenario --
 * along with the screen capture, which is what turns it into a black screen.
 */
internal class SplitTouchSafeContainer(context: Context) : FrameLayout(context) {

    override fun dispatchTouchEvent(event: MotionEvent): Boolean =
        try {
            super.dispatchTouchEvent(event)
        } catch (badPointer: IllegalArgumentException) {
            Log.w(TAG, "Dropping a touch event the framework could not dispatch", badPointer)
            false
        }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean =
        try {
            super.onInterceptTouchEvent(event)
        } catch (badPointer: IllegalArgumentException) {
            Log.w(TAG, "Dropping a touch event the framework could not intercept", badPointer)
            false
        }

    companion object {

        /**
         * Wrap [view] so it can be added to a split touch window, or hand back [view]
         * itself where the guard cannot be built.
         *
         * Degrading rather than failing: the guard turns a framework crash into a
         * dropped touch, so running without it is exactly the behaviour that existed
         * before it, and never a reason to refuse to show the menu at all.
         */
        fun wrapOrSelf(view: ViewGroup): ViewGroup =
            try {
                SplitTouchSafeContainer(view.context).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    addView(view)
                }
            } catch (cannotInflate: RuntimeException) {
                Log.w(TAG, "Can't build the touch guard, the menu runs without it", cannotInflate)
                view
            }
    }
}

private const val TAG = "SplitTouchSafeContainer"
