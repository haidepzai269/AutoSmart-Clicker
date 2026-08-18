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

#ifndef KLICK_R_DETECTOR_HPP
#define KLICK_R_DETECTOR_HPP

#include <unordered_map>

#include <opencv2/imgproc/imgproc.hpp>

#include "matching/template_matcher.hpp"
#include "matching/template_matching_result.hpp"
#include "images/condition_image.hpp"
#include "images/screen_image.hpp"

namespace smartautoclicker {

    class Detector {

    private:
        /**
         * What a condition was answered last time, and under which question.
         *
         * Everything the answer depends on is recorded next to it: ask the same question about the
         * same pixels and the answer cannot have changed, so it does not have to be computed again.
         */
        struct ConditionCache {
            /** Frame this was computed on. Only the frame just before the current one can be reused. */
            long long frameIndex = -1;
            cv::Rect detectionArea;
            cv::Size conditionSize;
            int threshold = -1;
            /**
             * Seeded outside the range the Java side can send, so a fresh entry never reads as
             * "same question" against a real value -- COLOR_GATE_DISABLED is itself a real value.
             */
            int colorTolerance = -2;
            TemplateMatchingResult result;
        };

        std::unique_ptr<ScreenImage> screenImage = std::make_unique<ScreenImage>();
        std::unique_ptr<ConditionImage> conditionImage = std::make_unique<ConditionImage>();
        std::unique_ptr<TemplateMatcher> templateMatcher = std::make_unique<TemplateMatcher>();

        /**
         * Copy of the frame that came before the current one.
         *
         * A copy, not a reference: the frames come from a pool of reused bitmaps, so the previous
         * one is overwritten in place by the next.
         */
        std::unique_ptr<cv::Mat> previousScreenMat = std::make_unique<cv::Mat>();
        std::unordered_map<long long, ConditionCache> conditionCaches;
        long long frameIndex = 0;

        [[nodiscard]] bool isRoiValidForDetection(const cv::Rect& roi) const;
        [[nodiscard]] bool isRegionUnchanged(const cv::Rect& roi) const;

    public:

        Detector() = default;

        void setScreenImage(std::unique_ptr<cv::Mat> screenColorMat, const char* metricsTag);

        TemplateMatchingResult* detectCondition(
                long long conditionId,
                std::unique_ptr<cv::Mat> conditionMat,
                int targetConditionWidth,
                int targetConditionHeight,
                const cv::Rect& roi,
                int threshold,
                int colorTolerance);
    };
}

#endif //KLICK_R_DETECTOR_HPP
