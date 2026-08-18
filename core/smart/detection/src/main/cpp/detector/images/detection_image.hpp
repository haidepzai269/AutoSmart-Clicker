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

#ifndef KLICK_R_DETECTION_IMAGE_HPP
#define KLICK_R_DETECTION_IMAGE_HPP

#include <opencv2/core/types.hpp>

namespace smartautoclicker {

    class DetectionImage {

    protected:
        /** The image as provided by Android: RGBA, 8 bits per channel. */
        std::unique_ptr<cv::Mat> colorMat = std::make_unique<cv::Mat>();
        /**
         * The image the matching actually runs on: the three colour channels, alpha dropped.
         *
         * Matching used to run on a grayscale copy, which threw the colours away before any
         * decision was made and left the shape as the only evidence. cv::matchTemplate handles
         * multi channel images natively (the sums are done over all channels, with a separate
         * mean per channel), so the colours can take part in the score itself instead of being
         * bolted back on afterwards.
         *
         * Alpha is excluded on purpose: it carries no colour, and on a screen capture it is a
         * constant, so it would only add a channel with no variance to the correlation.
         */
        std::unique_ptr<cv::Mat> matchMat = std::make_unique<cv::Mat>();
        /**
         * The same image with a single channel, used to *find* candidates rather than to judge them.
         *
         * Sliding a template over a whole screen is the expensive half of detection, and it costs one pass per
         * channel: measured on the target device, 49ms in colour against 15ms in grey for the same 960x540 screen.
         * Grey is the looser of the two -- two colours can share a grey level, so anything colour would have found
         * is still in what grey proposes -- which makes it usable as a search, but never as a verdict. The colour
         * verification each candidate then goes through is what rejects the impostors grey lets in, and it runs on
         * a handful of positions instead of a million.
         */
        std::unique_ptr<cv::Mat> grayMat = std::make_unique<cv::Mat>();

    public:
        [[nodiscard]] const cv::Mat* getColorMat() const;
        [[nodiscard]] const cv::Mat* getMatchMat() const;
        [[nodiscard]] const cv::Mat* getGrayMat() const;
        [[nodiscard]] cv::Rect getRoi() const;
    };
}

#endif //KLICK_R_DETECTION_IMAGE_HPP
