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
package com.buzbuz.smartautoclicker.core.common.rootinput

/**
 * What became of a gesture handed to the evdev injection path.
 *
 * Three ways of not being injected, kept apart on purpose. They used to share a single false, which
 * read the same to every caller while there was always an accessibility service waiting to take the
 * gesture instead. Running without one turned that into a gesture nobody performed and nobody
 * mentioned.
 */
enum class InjectionOutcome {

    /** Injected through the evdev node. Nothing else to do. */
    DISPATCHED,

    /** The path is not up -- no root, switched off, or the daemon has not started yet. */
    NOT_READY,

    /**
     * The path is up and refused this particular gesture, because it could not have injected it
     * correctly: a batch wide enough to land on a slot a background lane is holding, or a display
     * whose size no longer matches the axis range after a rotation.
     *
     * Not a failure of the path, and not a reason to stop using it for the next gesture.
     */
    DECLINED,

    /** The path tried and the daemon did not carry it out. */
    FAILED,
}
