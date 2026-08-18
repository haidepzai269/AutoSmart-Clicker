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

#ifndef KLICK_R_CONDITION_IMAGE_HPP
#define KLICK_R_CONDITION_IMAGE_HPP

#include "detection_image.hpp"

namespace smartautoclicker {

    /**
     * Standard deviation, in levels, under which a channel is considered to carry no shape.
     *
     * Below this the channel is nearly a constant. Anything normalising by its deviation -- the
     * correlation used for matching, first of all -- is then dividing by almost nothing, and
     * answers with a near perfect score for noise.
     */
    constexpr double FLAT_CHANNEL_STD_DEV = 3.0;

    /**
     * How much of a condition's contrast must survive the conversion to grey for grey to be allowed to search for it.
     *
     * Grey is a projection, and a projection loses things. Two colours can share a grey level -- the detector's own
     * test uses a red and a green chosen so that they do -- and a shape made of nothing but those two colours becomes
     * a uniform patch with no shape left to find. Searching that in grey does not return the wrong place, it returns
     * nowhere, and the condition simply stops being detected.
     *
     * So the decision is measured rather than assumed: the deviation the grey copy still carries, against the most
     * any single colour channel carries. Keep enough of it and grey is a cheaper way to find the same thing; keep too
     * little and the colours are what the shape is made of, so the search stays in colour.
     */
    constexpr double GRAY_CONTRAST_RETENTION = 0.5;

    /**
     * How far from the condition's own average level a pixel has to sit, in standard deviations,
     * to count as carrying the shape rather than the background it was captured over.
     *
     * One deviation, because the point is to separate the subject from a background that fills most
     * of a typical crop, not to find an edge. Tighter and a subject with soft shading starts losing
     * its own pixels; looser and the background comes back in and takes the average with it.
     */
    constexpr double COLOR_SAMPLE_STD_DEVS = 1.0;

    /**
     * Fewest pixels the colour gate will read.
     *
     * Under this the average is noise, and a gate answering off noise is worse than no gate. The
     * whole condition is read instead -- less discriminating, but it is at least measuring
     * something.
     */
    constexpr int MIN_COLOR_SAMPLES = 16;

    class ConditionImage : public DetectionImage {

    private:
        /**
         * Which pixels of the condition are part of it, 0 or 255, single channel.
         *
         * Empty whenever the condition is fully opaque, which is the case for everything captured
         * from the screen: a rectangular crop has nothing to exclude. It fills in for conditions
         * carrying real transparency, where the corners of the rectangle belong to whatever was
         * behind the shape and must not be allowed to vote on the match.
         */
        std::unique_ptr<cv::Mat> maskMat = std::make_unique<cv::Mat>();
        /** Same, inverted. Kept because it is needed once per candidate and never changes. */
        std::unique_ptr<cv::Mat> maskMatInverted = std::make_unique<cv::Mat>();
        bool masked = false;
        /** True when no colour channel carries any contrast: a plain block of colour. */
        bool flat = false;
        /** True when the grey copy keeps enough of the shape for a grey search to find this condition. */
        bool graySearchable = false;
        /**
         * Average level of each colour channel over the condition, transparent pixels excluded.
         *
         * The one thing the correlation used for matching cannot see. It subtracts this very value
         * from every pixel before scoring, which is what lets a white shape and an orange shape of
         * the same outline come out with the same score. Kept here so the colour gate can hold a
         * candidate to it without recomputing anything per frame.
         */
        cv::Scalar colorMean;

        /**
         * Which pixels carry the shape rather than the background it was captured over, 0 or 255,
         * single channel. Empty when nothing stands out enough to be worth singling out.
         *
         * Two kinds of crop reach this code and they fail opposite ways. A wide one -- a player
         * measured while this was written came out 95% pitch, 5% kit -- averages out to the colour
         * of its background, so repainting the subject moves [colorMean] by ten levels and any
         * tolerance loose enough to survive video compression lets it through. A tight one is
         * almost entirely subject, and it is the *overall* average that carries the answer while
         * the pixels standing out are its darker edges.
         *
         * Neither sample is right on its own, so the gate measures both and answers on the worse of
         * the two: the colours have to agree overall *and* where the shape is.
         */
        std::unique_ptr<cv::Mat> colorSampleMask = std::make_unique<cv::Mat>();
        /** Average level of each colour channel over [colorSampleMask]. Unused while it is empty. */
        cv::Scalar salientColorMean;

        void refreshMask();
        void refreshFlatness();
        void refreshGraySearchable();
        void refreshColorSampling();

    public:
        void processNewData(std::unique_ptr<cv::Mat> newData, int targetWidth, int targetHeight);

        [[nodiscard]] bool isFlat() const;
        [[nodiscard]] bool isGraySearchable() const;
        [[nodiscard]] bool hasMask() const;
        [[nodiscard]] const cv::Mat* getMask() const;
        [[nodiscard]] const cv::Mat* getInvertedMask() const;
        [[nodiscard]] const cv::Scalar& getColorMean() const;
        [[nodiscard]] const cv::Scalar& getSalientColorMean() const;
        /** The pixels carrying the shape. Empty when none stood out, and then there is no second sample. */
        [[nodiscard]] const cv::Mat* getColorSampleMask() const;
    };
}

#endif //KLICK_R_CONDITION_IMAGE_HPP
