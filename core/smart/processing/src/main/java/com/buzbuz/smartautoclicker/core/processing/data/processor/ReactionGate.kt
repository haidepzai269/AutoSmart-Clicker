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
package com.buzbuz.smartautoclicker.core.processing.data.processor

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToLong
import kotlin.random.Random

/**
 * Holds an event back for as long as a person would have taken to answer it.
 *
 * A deadline, never a wait. The obvious way to add a reaction time is to sleep before injecting, and it is the wrong
 * one here: the detection loop executes actions inline, so every millisecond slept is a millisecond the app is blind,
 * and the loop was only just freed from exactly that. This records *when* an event becomes answerable and lets the
 * loop keep looking; the event fires on whichever later pass finds the deadline reached.
 *
 * Three things fall out of doing it this way rather than with a sleep:
 *  - the delay actually realised is the drawn one rounded up to the next pass, so the pass rate adds its own spread
 *    on top of the drawn spread -- variance nobody had to invent;
 *  - a condition that disappears before its deadline is never answered, which is a person failing to get there in
 *    time. An app that never once misses is telling on itself as loudly as one that answers in 40ms;
 *  - the deadline is set when the conditions *appear*, not on every pass they remain true, so an event that stays
 *    fulfilled stops being re-fired at the loop's own cadence.
 */
internal class ReactionGate(
    private val random: Random = Random(System.nanoTime()),
    private val nowMs: () -> Long = System::currentTimeMillis,
) {

    /** When each armed event becomes answerable, keyed by event id. Absent means its conditions are not met. */
    private val readyAtMs: MutableMap<Long, Long> = HashMap()

    /**
     * Whether this event may act now.
     *
     * @param eventId the event being considered.
     * @param fulfilled whether its conditions are met on this pass.
     * @param humanReaction false to answer immediately, which is the default and what everything did before.
     */
    fun canAct(eventId: Long, fulfilled: Boolean, humanReaction: Boolean): Boolean {
        if (!fulfilled) {
            // Gone before it was answered: the moment has passed, and the next appearance starts its own reaction.
            readyAtMs.remove(eventId)
            return false
        }

        if (!humanReaction) {
            readyAtMs.remove(eventId)
            return true
        }

        val now = nowMs()
        val readyAt = readyAtMs[eventId]

        if (readyAt == null) {
            readyAtMs[eventId] = now + nextReactionMs()
            return false
        }

        if (now < readyAt) return false

        // Answered. Cleared rather than kept, so a condition that stays on screen is not fired again on the next
        // pass; it has to disappear and come back, which is one reaction per appearance.
        readyAtMs.remove(eventId)
        return true
    }

    /** Forget every pending reaction. */
    fun reset() {
        readyAtMs.clear()
    }

    /**
     * How long this reaction takes, in milliseconds.
     *
     * Log-normal rather than a range: reaction times have a hard floor, a mode close to it, and a long tail of
     * lapses. Drawing uniformly between two bounds produces a flat plateau with vertical walls at both ends, which
     * is the shape this project has been removing everywhere else.
     */
    private fun nextReactionMs(): Long {
        val u1 = random.nextDouble().coerceAtLeast(MIN_UNIFORM)
        val u2 = random.nextDouble()
        val gaussian = kotlin.math.sqrt(-2.0 * ln(u1)) * kotlin.math.cos(2.0 * Math.PI * u2)

        val drawn = REACTION_FLOOR_MS + exp(REACTION_LOG_MEAN + REACTION_LOG_DEVIATION * gaussian)
        return drawn.roundToLong().coerceAtMost(REACTION_CEILING_MS)
    }

    private companion object {
        /** Nothing answers faster than this, whatever the draw. */
        private const val REACTION_FLOOR_MS = 190.0
        /** Median of the part above the floor: exp(4.0) ~= 55ms, so a median reaction near 245ms. */
        private const val REACTION_LOG_MEAN = 4.0
        private const val REACTION_LOG_DEVIATION = 0.55
        /** A lapse, not a nap: past this the play is gone anyway. */
        private const val REACTION_CEILING_MS = 900L
        private const val MIN_UNIFORM = 1e-12
    }
}
