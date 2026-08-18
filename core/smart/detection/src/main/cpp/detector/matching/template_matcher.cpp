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

#include <cmath>
#include <vector>

#include <opencv2/imgproc/imgproc.hpp>
#include <opencv2/imgproc/imgproc_c.h>

#include "template_matcher.hpp"
#include "../../logs/log.h"
#include "../../utils/roi.h"


using namespace smartautoclicker;

namespace {
    /**
     * How far apart, in levels, two flat channels are allowed to be before the candidate is
     * rejected outright. A channel with no shape still has a level, and a red button is not a blue
     * button however well their outlines agree.
     */
    constexpr double FLAT_CHANNEL_TOLERANCE = 20.0;
    /**
     * Level difference at which a fully flat condition scores zero, so that a flat condition lands
     * on the same 0 to 1 scale as a correlated one and the user's threshold keeps its meaning.
     */
    constexpr double FLAT_SCORE_RANGE = 32.0;
    /** Returned when a candidate cannot be scored at all. */
    constexpr double SCORE_REJECTED = -1.0;
    /**
     * How many candidates the search is allowed to hand over before giving up.
     *
     * Every rejected candidate costs a blank out and a fresh scan of the result map. Ranking
     * methods that are not mean centered sit high nearly everywhere, so the score alone is a weak
     * brake: past a few dozen candidates the right one was not in there.
     */
    constexpr int MAX_CANDIDATES = 32;
}


void TemplateMatcher::reset() {
    currentMatchingResult.reset();
}

TemplateMatchingResult *TemplateMatcher::getMatchingResults() {
    return &currentMatchingResult;
}

void TemplateMatcher::matchTemplate(
        const ScreenImage& screenImage,
        const ConditionImage& condition,
        const cv::Rect& detectionArea,
        int threshold,
        int colorTolerance
) {

    /*
     * Which image the *search* runs on. The verdict is always colour; this only decides what proposes candidates.
     *
     * Grey costs a third of colour, so an ordinary condition searches there and lets the colour verification below
     * throw out what shares a grey level with it. Four kinds of condition cannot: a masked one, because the mask
     * would have to be searched with in the same depth as the image; a flat one, which carries no shape at all and
     * is recognised *by* its colour; one whose shape does not survive the conversion, measured per condition
     * rather than assumed -- grey is a projection, and what it drops it cannot be asked to find; and one with the
     * colour gate on.
     *
     * That last one is not about what grey can find, it is about how many tries the search gets. Grey cannot tell
     * the wanted colour from the unwanted one, so it happily proposes every repaint of the shape, and each one the
     * gate rejects costs a candidate out of MAX_CANDIDATES. Put enough of them on screen ahead of the real match
     * and the search gives up before reaching it -- the gate would have turned a wrong detection into no detection
     * at all, which is the harder failure to notice. Searching in colour puts the right one at the top instead.
     */
    const bool searchInGray =
            !condition.hasMask() && !condition.isFlat() && condition.isGraySearchable() &&
            colorTolerance == COLOR_GATE_DISABLED;

    // Crop the screen image to get only the detection area
    cv::Mat screenCroppedMat = searchInGray ?
            screenImage.cropGray(detectionArea) : screenImage.cropMatch(detectionArea);
    if (screenCroppedMat.empty()) {
        LOGE("TemplateMatcher", "screenCroppedMat is empty after cropping.");
        return;
    }

    const cv::Mat* conditionMat = searchInGray ? condition.getGrayMat() : condition.getMatchMat();

    // Initialize result mat
    cv::Mat newResultsMat = cv::Mat(
            std::max(screenCroppedMat.rows - conditionMat->rows + 1, 0),
            std::max(screenCroppedMat.cols - conditionMat->cols + 1, 0),
            CV_32F);

    try {
        // Run OpenCv template matching. Both images carry their three colour channels here: the
        // sums are done over all of them, with a separate mean per channel, so the colours are
        // part of the score instead of being checked after the fact.
        //
        // A masked condition has to be ranked with the mask applied, otherwise the pixels it
        // excludes -- whatever happened to be behind the shape -- decide where it looks. Of the
        // methods OpenCV accepts a mask for, this is the one whose scale still reads as "higher is
        // better". It is not mean centered and so is loose on its own, which is fine here: the
        // verification below scores the candidates it proposes properly, and rejects them.
        if (condition.hasMask()) {
            cv::matchTemplate(
                    screenCroppedMat,
                    *conditionMat,
                    newResultsMat,
                    cv::TM_CCORR_NORMED,
                    *condition.getMask());
            // Masked matching divides by a per position norm that can be zero, and OpenCV lets the
            // resulting NaN through. Left alone it poisons minMaxLoc for the whole map.
            cv::patchNaNs(newResultsMat, 0.0);
        }
        // A condition with no contrast at all -- a plain block of colour -- cannot be ranked by
        // correlation: it normalises by a deviation of zero. Such a condition is identified by its
        // colour rather than by its shape, so rank it on how far the colours are instead, and flip
        // the result so that higher still means better for everything downstream.
        else if (condition.isFlat()) {
            cv::matchTemplate(
                    screenCroppedMat,
                    *conditionMat,
                    newResultsMat,
                    cv::TM_SQDIFF_NORMED);
            cv::subtract(cv::Scalar::all(1.0), newResultsMat, newResultsMat);
        } else {
            cv::matchTemplate(
                    screenCroppedMat,
                    *conditionMat,
                    newResultsMat,
                    cv::TM_CCOEFF_NORMED);
        }
    } catch (const cv::Exception& e) {
        LOGE("TemplateMatcher", "OpenCV Exception caught: %s", e.what());
        throw;
    } catch (const std::exception& e) {
        LOGE("TemplateMatcher", "Standard Exception caught: %s", e.what());
        throw; // Rethrow
    } catch (...) {
        LOGE("TemplateMatcher", "Unknown exception caught!");
        throw std::runtime_error("Unknown exception in TemplateMatcher");
    } // Rethrow the Exceptions to be caught by the JNI wrapper

    // Parse result Mat to check for matching
    parseMatchingResult(
            screenImage, condition, detectionArea, threshold, colorTolerance, newResultsMat, searchInGray);
}

void TemplateMatcher::parseMatchingResult(
        const ScreenImage& screenImage,
        const ConditionImage& condition,
        const cv::Rect& detectionArea,
        int threshold,
        int colorTolerance,
        cv::Mat& matchingResult,
        bool searchedInGray
) {
    const cv::Mat* conditionMat = condition.getMatchMat();
    const double minConfidence = getMinConfidence(threshold);

    /*
     * How far below the accepted score a candidate may rank and still be looked at.
     *
     * The scores on this map came from grey, and the score that decides comes from colour; the two do not have to
     * agree to the decimal. Holding a grey search to the colour threshold would drop matches the colour verification
     * was about to accept -- a miss caused by the search, not by the evidence. The looseness costs nothing but a few
     * more verifications, each bounded by MAX_CANDIDATES, and none of them can accept anything on their own.
     */
    const double searchConfidence = searchedInGray ?
            std::max(minConfidence - GRAY_SEARCH_MARGIN, 0.0) : minConfidence;
    int examinedCandidates = 0;

    while (!currentMatchingResult.isDetected()) {

        // Running out of candidates is not the same thing as the condition not being there: the
        // real match may have been sitting just past the cut. Say so, because a colour gate makes
        // this reachable in a way it was not before -- every rejection spends one.
        if (examinedCandidates++ >= MAX_CANDIDATES) {
            LOGW("TemplateMatcher", "Giving up after %d candidates (masked=%d, flat=%d, colorTolerance=%d)",
                 MAX_CANDIDATES, condition.hasMask(), condition.isFlat(), colorTolerance);
            break;
        }

        // Mark previous results as invalid, if any
        if (!currentMatchingResult.getResultArea().empty()) {
            currentMatchingResult.invalidateCurrentResult(*conditionMat, matchingResult);
        }

        // Look for new best match
        currentMatchingResult.updateResults(detectionArea, *conditionMat, matchingResult);

        // Check if the highest result is above threshold. If not, we will never find.
        if (currentMatchingResult.getCandidateConfidence() <= searchConfidence) break;

        // Check if result area is valid. If not, check next possible match
        if (!isRoiBiggerOrEquals(screenImage.getRoi(), currentMatchingResult.getResultArea())) continue;

        // Score this candidate on its own before accepting it.
        const double verifiedConfidence = verifyCandidate(
                screenImage, condition, currentMatchingResult.getResultArea(), colorTolerance);

        if (verifiedConfidence >= minConfidence) {
            currentMatchingResult.markResultAsDetected(verifiedConfidence);
        }
    }
}

double TemplateMatcher::widestChannelGap(
        const cv::Scalar& first,
        const cv::Scalar& second,
        int channels
) {
    double widest = 0.0;
    for (int channel = 0; channel < channels; channel++) {
        widest = std::max(widest, std::abs(first[channel] - second[channel]));
    }
    return widest;
}

bool TemplateMatcher::passesColorGate(
        const cv::Mat& screenRoi,
        const ConditionImage& condition,
        int colorTolerance
) {
    if (colorTolerance == COLOR_GATE_DISABLED) return true;

    const int channels = screenRoi.channels();

    // The whole subject, as it was captured. On a tight crop this is the sample that carries the
    // answer: nearly every pixel is the thing, so repainting the thing moves it by nearly the full
    // distance between the two colours.
    const cv::Scalar overallScreenColor = condition.hasMask() ?
            cv::mean(screenRoi, *condition.getMask()) : cv::mean(screenRoi);
    double gap = widestChannelGap(condition.getColorMean(), overallScreenColor, channels);

    // The pixels carrying the shape. On a wide crop the average above is mostly whatever the
    // subject was standing on, identical in both colours, and this is the sample that sees the
    // repaint at all. Worse of the two decides -- either sample catching it is enough.
    const cv::Mat* salientMask = condition.getColorSampleMask();
    if (salientMask && !salientMask->empty()) {
        gap = std::max(
                gap,
                widestChannelGap(
                        condition.getSalientColorMean(),
                        cv::mean(screenRoi, *salientMask),
                        channels));
    }

    if (gap > colorTolerance) {
        LOGD("TemplateMatcher", "Colour gate rejected a candidate: gap=%.1f, tolerance=%d",
             gap, colorTolerance);
        return false;
    }

    return true;
}

double TemplateMatcher::verifyCandidate(
        const ScreenImage& screenImage,
        const ConditionImage& condition,
        const cv::Rect& candidateArea,
        int colorTolerance
) {
    const cv::Mat* conditionMat = condition.getMatchMat();
    const cv::Mat screenRoi = screenImage.cropMatch(candidateArea);

    // Clipped at a screen edge: there is nothing complete to compare against.
    if (screenRoi.empty() || screenRoi.size() != conditionMat->size()) return SCORE_REJECTED;

    /*
     * The colour question, asked before the shape question and kept separate from it.
     *
     * Separate because the two failures are told apart by whoever has to debug this later: a
     * candidate that is the wrong shape and one that is the right shape in the wrong colour are
     * not the same complaint. First because it is three channel averages against three others,
     * where the shape score below splits, converts and correlates whole matrices -- there is no
     * reason to pay for that on a candidate the colour already ruled out.
     */
    if (!passesColorGate(screenRoi, condition, colorTolerance)) return SCORE_REJECTED;

    const cv::Mat* mask = condition.hasMask() ? condition.getMask() : nullptr;
    const cv::Mat* maskInverted = condition.hasMask() ? condition.getInvertedMask() : nullptr;

    const double sampleCount = mask ?
            (double) cv::countNonZero(*mask) :
            (double) (conditionMat->rows * conditionMat->cols);
    if (sampleCount <= 0.0) return SCORE_REJECTED;

    cv::Mat conditionFloat, screenFloat;
    conditionMat->convertTo(conditionFloat, CV_32F);
    screenRoi.convertTo(screenFloat, CV_32F);

    std::vector<cv::Mat> conditionChannels, screenChannels;
    cv::split(conditionFloat, conditionChannels);
    cv::split(screenFloat, screenChannels);

    double correlationSum = 0.0;
    int correlatedChannels = 0;
    double flatDifferenceSum = 0.0;
    int flatChannels = 0;

    for (size_t channel = 0; channel < conditionChannels.size(); channel++) {
        const cv::Mat& conditionChannel = conditionChannels[channel];
        const cv::Mat& screenChannel = screenChannels[channel];

        const double conditionMean = mask ?
                cv::mean(conditionChannel, *mask)[0] : cv::mean(conditionChannel)[0];
        const double screenMean = mask ?
                cv::mean(screenChannel, *mask)[0] : cv::mean(screenChannel)[0];

        cv::Mat conditionDeviation = conditionChannel - conditionMean;
        cv::Mat screenDeviation = screenChannel - screenMean;
        // Excluded pixels are zeroed on both sides, so they add nothing to any of the sums below.
        if (maskInverted) {
            conditionDeviation.setTo(0.0, *maskInverted);
            screenDeviation.setTo(0.0, *maskInverted);
        }

        const double conditionEnergy = conditionDeviation.dot(conditionDeviation);
        const double screenEnergy = screenDeviation.dot(screenDeviation);

        if (std::sqrt(conditionEnergy / sampleCount) < FLAT_CHANNEL_STD_DEV) {
            // No shape to correlate on this channel. Its level is the only thing it can be held to.
            flatDifferenceSum += std::abs(conditionMean - screenMean);
            flatChannels++;
            continue;
        }

        // The condition has contrast here but the screen has none: not the same thing.
        if (screenEnergy <= 0.0) return SCORE_REJECTED;

        correlationSum += conditionDeviation.dot(screenDeviation) / std::sqrt(conditionEnergy * screenEnergy);
        correlatedChannels++;
    }

    if (flatChannels > 0) {
        const double averageFlatDifference = flatDifferenceSum / flatChannels;

        // Nothing but flat channels: the condition is a plain block of colour. Its identity is that
        // colour, so score how close the levels are, on the same scale as a correlation.
        if (correlatedChannels == 0) {
            return std::max(SCORE_REJECTED, 1.0 - (averageFlatDifference / FLAT_SCORE_RANGE));
        }

        // Otherwise the shape carries the match, but a flat channel that sits at a clearly
        // different level still means a different colour.
        if (averageFlatDifference > FLAT_CHANNEL_TOLERANCE) return SCORE_REJECTED;
    }

    if (correlatedChannels == 0) return SCORE_REJECTED;
    return correlationSum / correlatedChannels;
}

bool TemplateMatcher::isConfidenceValid(double confidence, int threshold) {
    return confidence > getMinConfidence(threshold);
}

double TemplateMatcher::getMinConfidence(int threshold) {
    return (100.0 - threshold) / 100.0;
}
