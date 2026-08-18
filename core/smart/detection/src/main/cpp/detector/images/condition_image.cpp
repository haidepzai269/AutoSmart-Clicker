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

#include <algorithm>
#include <opencv2/imgproc/imgproc.hpp>
#include "condition_image.hpp"
#include "../../logs/log.h"

using namespace smartautoclicker;

namespace {
    /** Alpha value at and above which a pixel is fully part of the condition. */
    constexpr double ALPHA_MASK_THRESHOLD = 127.0;
    /** A mask keeping fewer pixels than this describes no shape worth matching. */
    constexpr int MIN_MASK_PIXELS = 16;
    /** Index of the alpha channel in the RGBA data Android hands over. */
    constexpr int ALPHA_CHANNEL = 3;
}

void ConditionImage::processNewData(std::unique_ptr<cv::Mat> newData, int targetWidth, int targetHeight) {
    if (!newData || newData->empty()) return;

    // Java BitmapFactory allow to read and scale down at the same time, saving memory on the java heap.
    // But it can only scale down to a power of 2, so it usually won't have the exact required size.
    // This second exact scaling by OpenCv is a trade-off between memory and execution time.
    if (newData->cols == targetWidth && newData->rows == targetHeight) {
        this->colorMat = std::move(newData);
    } else {
        cv::resize(
                *newData,
                *(this->colorMat),
                cv::Size(targetWidth, targetHeight),
                0, 0,
                cv::INTER_AREA);
    }

    cv::cvtColor(*colorMat, *matchMat, cv::COLOR_RGBA2RGB);
    cv::cvtColor(*colorMat, *grayMat, cv::COLOR_RGBA2GRAY);
    refreshMask();
    // After the mask: the colour of a condition is the colour of the pixels that belong to it, and
    // the corners of a transparent one belong to whatever was behind the shape.
    refreshColorSampling();
    refreshFlatness();
    refreshGraySearchable();
}

void ConditionImage::refreshColorSampling() {
    colorSampleMask->release();
    colorMean = cv::Scalar::all(0.0);
    salientColorMean = cv::Scalar::all(0.0);
    if (matchMat->empty() || grayMat->empty()) return;

    colorMean = masked ? cv::mean(*matchMat, *maskMat) : cv::mean(*matchMat);

    cv::Scalar grayMean, grayStdDev;
    if (masked) cv::meanStdDev(*grayMat, grayMean, grayStdDev, *maskMat);
    else cv::meanStdDev(*grayMat, grayMean, grayStdDev);

    // A condition with no contrast is a plain block of colour: every pixel is the subject, there is
    // nothing to single out, and the average above already is the answer.
    if (grayStdDev[0] < FLAT_CHANNEL_STD_DEV) return;

    cv::Mat distanceToMean;
    cv::absdiff(*grayMat, cv::Scalar::all(grayMean[0]), distanceToMean);

    cv::Mat salient;
    cv::threshold(
            distanceToMean, salient, grayStdDev[0] * COLOR_SAMPLE_STD_DEVS, 255.0, cv::THRESH_BINARY);
    // Transparent pixels are not part of the shape however far their level sits from the mean.
    if (masked) cv::bitwise_and(salient, *maskMat, salient);

    // Too few to average: the second opinion would be noise, and the gate is better off with one
    // honest sample than two where one is made up.
    const int sampleCount = cv::countNonZero(salient);
    if (sampleCount < MIN_COLOR_SAMPLES) {
        LOGD("ConditionImage", "No second colour sample, only %d pixels stood out", sampleCount);
        return;
    }

    salient.copyTo(*colorSampleMask);
    salientColorMean = cv::mean(*matchMat, *colorSampleMask);
}

void ConditionImage::refreshGraySearchable() {
    graySearchable = false;
    if (grayMat->empty() || matchMat->empty()) return;

    cv::Scalar grayMean, grayStdDev;
    if (masked) cv::meanStdDev(*grayMat, grayMean, grayStdDev, *maskMat);
    else cv::meanStdDev(*grayMat, grayMean, grayStdDev);

    // Nothing left to correlate against: this is the uniform patch case, and it is not a matter of degree.
    if (grayStdDev[0] < FLAT_CHANNEL_STD_DEV) return;

    cv::Scalar colorMean, colorStdDev;
    if (masked) cv::meanStdDev(*matchMat, colorMean, colorStdDev, *maskMat);
    else cv::meanStdDev(*matchMat, colorMean, colorStdDev);

    double strongestChannel = 0.0;
    for (int channel = 0; channel < matchMat->channels(); channel++) {
        strongestChannel = std::max(strongestChannel, colorStdDev[channel]);
    }
    if (strongestChannel <= 0.0) return;

    graySearchable = (grayStdDev[0] / strongestChannel) >= GRAY_CONTRAST_RETENTION;
}

void ConditionImage::refreshFlatness() {
    flat = false;
    if (matchMat->empty()) return;

    cv::Scalar mean, standardDeviation;
    if (masked) cv::meanStdDev(*matchMat, mean, standardDeviation, *maskMat);
    else cv::meanStdDev(*matchMat, mean, standardDeviation);

    for (int channel = 0; channel < matchMat->channels(); channel++) {
        if (standardDeviation[channel] >= FLAT_CHANNEL_STD_DEV) return;
    }

    flat = true;
}

void ConditionImage::refreshMask() {
    masked = false;
    maskMat->release();
    maskMatInverted->release();

    if (colorMat->empty() || colorMat->channels() <= ALPHA_CHANNEL) return;

    cv::Mat alpha;
    cv::extractChannel(*colorMat, alpha, ALPHA_CHANNEL);

    // Anything captured from the screen comes back fully opaque. Checking the minimum first keeps
    // that -- the common case by far -- down to a single pass with no allocation behind it.
    double minAlpha, maxAlpha;
    cv::minMaxLoc(alpha, &minAlpha, &maxAlpha);
    if (minAlpha >= ALPHA_MASK_THRESHOLD) return;

    cv::threshold(alpha, *maskMat, ALPHA_MASK_THRESHOLD, 255.0, cv::THRESH_BINARY);

    // A mask down to a handful of pixels is worse than no mask: correlation over that many samples
    // says nothing, and it would match everywhere. Fall back to treating the image as opaque.
    const int keptPixels = cv::countNonZero(*maskMat);
    if (keptPixels < MIN_MASK_PIXELS) {
        LOGD("ConditionImage", "Ignoring condition mask, it only keeps %d pixels", keptPixels);
        maskMat->release();
        return;
    }

    cv::bitwise_not(*maskMat, *maskMatInverted);
    masked = true;
}

bool ConditionImage::isGraySearchable() const {
    return graySearchable;
}

bool ConditionImage::isFlat() const {
    return flat;
}

bool ConditionImage::hasMask() const {
    return masked;
}

const cv::Mat* ConditionImage::getMask() const {
    return maskMat.get();
}

const cv::Mat* ConditionImage::getInvertedMask() const {
    return maskMatInverted.get();
}

const cv::Scalar& ConditionImage::getColorMean() const {
    return colorMean;
}

const cv::Scalar& ConditionImage::getSalientColorMean() const {
    return salientColorMean;
}

const cv::Mat* ConditionImage::getColorSampleMask() const {
    return colorSampleMask.get();
}
