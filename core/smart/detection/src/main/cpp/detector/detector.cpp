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
#include <android/log.h>
#include <android/bitmap.h>
#include <memory>
#include <opencv2/imgproc/imgproc_c.h>

#include "../logs/log.h"
#include "../utils/roi.h"
#include "detector.hpp"

using namespace cv;
using namespace smartautoclicker;


void Detector::setScreenImage(std::unique_ptr<cv::Mat> screenColorMat, const char* metricsTag) {
    // Hold on to the frame being left behind before it is replaced: comparing the two is what says
    // whether a condition still has the same question to answer.
    const cv::Mat* currentMatchMat = screenImage->getMatchMat();
    if (currentMatchMat && !currentMatchMat->empty()) currentMatchMat->copyTo(*previousScreenMat);
    else previousScreenMat->release();

    if (!screenImage->processNewData(std::move(screenColorMat), metricsTag)) {
        // Nothing was taken in, so the frame did not move on. Drop the copy rather than let it be
        // compared against the frame it is a copy of, which would look like nothing ever changes.
        previousScreenMat->release();
        return;
    }

    frameIndex++;
}

TemplateMatchingResult* Detector::detectCondition(
        long long conditionId,
        std::unique_ptr<cv::Mat> conditionMat,
        int targetConditionWidth,
        int targetConditionHeight,
        const cv::Rect& roi,
        int threshold,
        int colorTolerance
) {
    const cv::Size conditionSize(targetConditionWidth, targetConditionHeight);

    // Same condition, same area, same thresholds, and not a pixel of that area moved since the
    // answer was worked out: it is the same answer. Every input the verdict depends on has to be
    // in here -- one left out and the user changes a setting to be handed back the old answer.
    auto cached = conditionCaches.find(conditionId);
    if (cached != conditionCaches.end() &&
            cached->second.frameIndex == frameIndex - 1 &&
            cached->second.threshold == threshold &&
            cached->second.colorTolerance == colorTolerance &&
            cached->second.detectionArea == roi &&
            cached->second.conditionSize == conditionSize &&
            isRegionUnchanged(roi)) {

        cached->second.frameIndex = frameIndex;
        return &cached->second.result;
    }

    templateMatcher->reset();

    // Load condition and resize to requested size
    conditionImage->processNewData(
            std::move(conditionMat),
            targetConditionWidth,
            targetConditionHeight);

    // Check if the condition fits in the detection area
    if (!isRoiValidForDetection(roi)) {
        return templateMatcher->getMatchingResults();
    }

    // Apply template matching and get global results
    templateMatcher->matchTemplate(
            *screenImage,
            *conditionImage,
            roi,
            threshold,
            colorTolerance);

    TemplateMatchingResult* result = templateMatcher->getMatchingResults();

    ConditionCache& cacheEntry = conditionCaches[conditionId];
    cacheEntry.frameIndex = frameIndex;
    cacheEntry.detectionArea = roi;
    cacheEntry.conditionSize = conditionSize;
    cacheEntry.threshold = threshold;
    cacheEntry.colorTolerance = colorTolerance;
    cacheEntry.result = *result;

    return result;
}

bool Detector::isRegionUnchanged(const cv::Rect& roi) const {
    const cv::Mat* currentMat = screenImage->getMatchMat();
    if (!currentMat || currentMat->empty() || previousScreenMat->empty()) return false;
    if (currentMat->size() != previousScreenMat->size()) return false;

    const cv::Rect bounds(0, 0, currentMat->cols, currentMat->rows);
    const cv::Rect validRoi = roi & bounds;
    if (validRoi.width <= 0 || validRoi.height <= 0) return false;

    // Exact equality on purpose: no tolerance to pick, and identical pixels cannot produce a
    // different result. Anything looser would be trading correctness for speed silently.
    return cv::norm((*currentMat)(validRoi), (*previousScreenMat)(validRoi), cv::NORM_INF) == 0.0;
}

bool Detector::isRoiValidForDetection(const cv::Rect& roi) const {
    cv::Rect screenRoi = screenImage->getRoi();
    cv::Rect conditionRoi = conditionImage->getRoi();

    if (!isRoiBiggerOrEquals(screenRoi, conditionRoi)) {
        LOGD("Detector", "Can't detectCondition, condition (w=%d, h=%d) is bigger than screen (w=%d, h=%d)",
             conditionRoi.width, conditionRoi.height, screenRoi.width, screenRoi.height);
        return false;
    }

    if (!isRoiContainsOrEquals(screenRoi, roi)) {
        LOGD("Detector", "Can't detectCondition, detection area (x=%d, y=%d, w=%d, h=%d) is not contained in screen (w=%d, h=%d)",
             roi.x, roi.y, roi.width, roi.height,
             screenRoi.width, screenRoi.height);
        return false;
    }

    if (!isRoiBiggerOrEquals(roi, conditionRoi)) {
        LOGD("Detector", "Can't detectCondition, condition (w=%d, h=%d) is bigger than detection area (x=%d, y=%d, w=%d, h=%d)",
             conditionRoi.width, conditionRoi.height, roi.x, roi.y, roi.width, roi.height);
        return false;
    }

    return true;
}
