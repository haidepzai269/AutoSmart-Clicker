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

#ifndef KLICK_R_TEMPLATE_MATCHER_HPP
#define KLICK_R_TEMPLATE_MATCHER_HPP

#include <opencv2/core/types.hpp>

#include "../images/condition_image.hpp"
#include "../images/screen_image.hpp"
#include "template_matching_result.hpp"

namespace smartautoclicker {

    /**
     * Slack given to the grey search stage, in confidence units.
     *
     * Only ever widens what gets verified; nothing is accepted on the strength of a grey score.
     */
    constexpr double GRAY_SEARCH_MARGIN = 0.10;

    /**
     * Colour tolerance value meaning the colour gate is off for this condition.
     *
     * Off is the default and stays the default: every scenario built before the gate existed was
     * calibrated against a matcher that ignores colour, and turning it on for them would change
     * what they detect without anyone asking.
     */
    constexpr int COLOR_GATE_DISABLED = -1;

    /**
     * Finds a condition on the screen, in two stages.
     *
     * The search stage slides the condition over the detection area with cv::matchTemplate and
     * ranks every position. It runs on the colour channels rather than on a grayscale copy, so two
     * shapes that only differ by their colour no longer score the same.
     *
     * The verification stage then re-scores the best candidate on its own, exactly, and only that
     * verdict decides. It exists because the search stage cannot do two things the check needs:
     * ignore the pixels a mask excludes, and tell apart a condition that carries no contrast at
     * all -- a flat coloured block -- from one whose shape is what identifies it. Correlation on a
     * flat image divides by an almost zero deviation and turns noise into a near perfect score,
     * which is how a bot ends up clicking on nothing.
     *
     * What this replaces was a single average colour comparison over the whole candidate: two
     * images with swapped colours average out the same, so it let through what it was meant to
     * catch.
     */
    class TemplateMatcher {

    private:
        TemplateMatchingResult currentMatchingResult;

        void parseMatchingResult(
                const ScreenImage& screenImage,
                const ConditionImage& condition,
                const cv::Rect& detectionArea,
                int threshold,
                int colorTolerance,
                cv::Mat& matchingResult,
                bool searchedInGray);

        /**
         * Score the candidate on its own, over the masked pixels only.
         *
         * @return a score in [-1; 1] comparable with the search stage scores, or -1 when the
         *         candidate cannot be scored at all.
         */
        static double verifyCandidate(
                const ScreenImage& screenImage,
                const ConditionImage& condition,
                const cv::Rect& candidateArea,
                int colorTolerance);

        /**
         * Whether the candidate's colours are close enough to the condition's to be the same thing.
         *
         * Compares average levels over two samples -- the whole subject and the pixels carrying its
         * shape -- and answers on whichever disagrees more, because which of the two sees a repaint
         * depends on how tightly the user cropped and neither is right on its own.
         *
         * Within a sample it answers on the widest single channel gap rather than on their average:
         * white and orange agree exactly on red, and averaging that agreement in is how a gate ends
         * up passing the pair it was added to separate.
         *
         * What it still cannot do is tell a light shape on a dark background from the same pair
         * swapped over, when the swap leaves both samples averaging the same. A condition with real
         * transparency answers that; this gate covers the case where the subject changed colour.
         */
        static bool passesColorGate(
                const cv::Mat& screenRoi,
                const ConditionImage& condition,
                int colorTolerance);

        /** Widest single channel disagreement between two average colours, in levels. */
        static double widestChannelGap(const cv::Scalar& first, const cv::Scalar& second, int channels);

        static bool isConfidenceValid(double confidence, int threshold);
        static double getMinConfidence(int threshold);

    public:
        void reset();
        void matchTemplate(
                const ScreenImage& screenImage,
                const ConditionImage& condition,
                const cv::Rect& detectionArea,
                int threshold,
                int colorTolerance);

        TemplateMatchingResult* getMatchingResults();

    };
}

#endif //KLICK_R_TEMPLATE_MATCHER_HPP
