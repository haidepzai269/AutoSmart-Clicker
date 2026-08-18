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
package com.buzbuz.smartautoclicker.core.common.rootinput.script

/**
 * Statistical shape of a human touch, used to schedule the events of a stroke.
 *
 * Every value in [EMULATOR_MOUSE] was measured, not invented: they come from a
 * `getevent -lt` capture of a real user clicking and dragging with a mouse inside
 * LDPlayer 9. Replacing them with guesses defeats the purpose of the backend, so
 * a new profile should always be derived from a fresh capture.
 */
internal data class HumanTouchProfile(
    /** Bounds of the press to release duration of a plain tap. */
    val holdUs: LongRange,
    /** Typical press to release duration; the distribution is skewed around it. */
    val holdMedianUs: Long,
    /** Pause between the press and the first movement of a drag. */
    val pressToMoveUs: LongRange,
    /** Interval between two movement samples of a drag. */
    val moveIntervalUs: LongRange,
    /**
     * Interval between two movement samples of a multi contact gesture. The
     * emulator drives those through a different code path, at a slower cadence
     * than a plain mouse drag.
     */
    val multiTouchMoveIntervalUs: LongRange,
    /** Delay between the press of one contact and the press of the next one. */
    val contactPressStaggerUs: LongRange,
    /**
     * ABS_MT_PRESSURE carried by the first contact of a multi touch gesture. A
     * plain tap carries none at all, so it stays [NO_PRESSURE] there.
     */
    val multiTouchPressure: Int,
    /** Probability that a movement sample is late, as the reference stream shows. */
    val moveHiccupChance: Double,
    /** Extra delay carried by a late movement sample. */
    val moveHiccupUs: Long,
    /** Time the finger stays still at the end of a drag before releasing. */
    val releaseDwellUs: LongRange,
    /** Time taken to travel from the press point to the offset of a held contact. */
    val holdTravelUs: LongRange,
    /** Interval between two micro movements of a contact that is being held in place. */
    val holdKeepAliveIntervalUs: LongRange,
    /** Amplitude of one such micro movement, in pixels. Never zero, or the contact freezes. */
    /** Probability that a tap carries hand tremor while pressed. */
    val tapTremorChance: Double,
    /** Number of movement samples emitted by a tremoring tap. */
    val tapTremorSamples: IntRange,
    /** Amplitude of a tremor sample, in pixels. */
    val tapTremorAmplitudePx: IntRange,
    /** Standard deviation of the noise added to a requested position. */
    val positionSigmaPx: Double,
    /**
     * How much of the previous position offset is kept, modelling a hand that
     * drifts slowly instead of teleporting around the target on every tap.
     */
    val positionDriftRetention: Double,
) {

    internal companion object {

        /**
         * Measured on LDPlayer 9, mouse driven, `/dev/input/event2`.
         *
         * - hold: 57.4, 64.2, 71.5, 80.6, 87.3, 94.6, 103.3 ms over 7 taps
         * - press to first move: 38.0 ms
         * - move interval: 6.96 to 9.31 ms, mean 8.2 ms (~122 Hz), one sample at 16.4 ms
         * - dwell before release: 258.9 ms
         * - tremor while pressed: 1 tap out of 7, 2 samples, 3 to 9 px
         *
         * Multi contact values come from a Ctrl driven pinch on the same device,
         * which the emulator emits through its own code path:
         * - sample interval: 13.4 to 17.3 ms (~63 Hz), slower than a mouse drag
         * - second contact pressed 423 us after the first one
         * - contacts moved in separate batches, 7 to 12 us apart
         * - ABS_MT_PRESSURE 2 on the first contact only, on its press only
         *
         * PROVISIONAL, not measured: [holdTravelUs]. No capture of a contact held down for a long
         * time exists yet, so these are extrapolated from the drag figures above
         * rather than observed. Replace them from a sustained hold capture before
         * treating the hold stream as validated.
         */
        val EMULATOR_MOUSE: HumanTouchProfile = HumanTouchProfile(
            holdUs = 57_000L..104_000L,
            holdMedianUs = 80_000L,
            pressToMoveUs = 25_000L..50_000L,
            moveIntervalUs = 6_960L..9_310L,
            multiTouchMoveIntervalUs = 13_400L..17_300L,
            contactPressStaggerUs = 300L..500L,
            multiTouchPressure = 2,
            moveHiccupChance = 0.09,
            moveHiccupUs = 16_400L,
            releaseDwellUs = 180_000L..320_000L,
            holdTravelUs = 80_000L..150_000L,
            holdKeepAliveIntervalUs = 300_000L..900_000L,
            tapTremorChance = 0.14,
            tapTremorSamples = 2..3,
            tapTremorAmplitudePx = 3..9,
            positionSigmaPx = 2.5,
            positionDriftRetention = 0.85,
        )
    }
}
