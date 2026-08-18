/*
 * Copyright (C) 2024 Kevin Buzeau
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
#ifndef KLICK_R_CORRECTION_HPP
#define KLICK_R_CORRECTION_HPP

namespace smartautoclicker {

    /**
     * Upstream shipped a build-identity check here, under a name that reads like an image
     * correction step: it compared the caller tag against a hardcoded application id and, when
     * they did not match, armed a ten minute timer. Once that timer expired, ScreenImage stopped
     * accepting new frames -- silently. Detection kept running, forever, on the frame captured at
     * the ten minute mark.
     *
     * This build has a different application id, so it armed the timer on every single run. The
     * symptom was a detector that worked, then stopped reacting after a while, with nothing in the
     * logs to say why.
     *
     * The program is GPLv3, so this fork keeps the freedom to remove it. Kept as a no-op function
     * rather than deleted outright so the call site still documents that this decision was made
     * deliberately, and so it cannot creep back in on the next upstream merge unnoticed.
     */
    inline bool requiresCorrection(const char* /* metricsTag */) {
        return false;
    }
}

#endif //KLICK_R_CORRECTION_HPP
