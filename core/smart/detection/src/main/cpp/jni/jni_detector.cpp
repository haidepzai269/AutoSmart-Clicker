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

#include "../detector/detector.hpp"
#include "jni.hpp"


using namespace smartautoclicker;

/**
 * This function is a helper providing the boiler plate code to return the native object from Java object.
 * The "nativePtr" is reached from this code, casted to Detector's pointer and returned. This will be used in
 * all our native methods wrappers to recover the object before invoking it's methods.
 */
Detector* getDetectorFromJavaRef(JNIEnv *env, jobject self) {
    jclass cls = env->GetObjectClass(self);
    if (!cls)
        env->FatalError("GetObjectClass failed");

    jfieldID nativeObjectPointerID = env->GetFieldID(cls, "nativePtr", "J");
    if (!nativeObjectPointerID)
        env->FatalError("GetFieldID failed");

    jlong nativeObjectPointer = env->GetLongField(self, nativeObjectPointerID);

    /*
     * Anything that is not a real pointer is nobody's detector.
     *
     * The Java side seeds the field with -1 and only fills it in from init(), so a detector closed before it was
     * initialised hands over 0xFFFF...FFFF -- which is not null, passes every `if (!detector)` guard, and gets
     * deleted: four unique_ptr members and a map destructed through that address, i.e. an immediate SIGSEGV taking
     * the whole process with it. The paths that close an uninitialised detector are the ones cleaning up after a
     * cancelled start, so this fires exactly where something has already gone wrong.
     */
    if (nativeObjectPointer <= 0) return nullptr;

    return reinterpret_cast<Detector *>(nativeObjectPointer);
}