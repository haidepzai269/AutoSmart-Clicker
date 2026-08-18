@file:Suppress("UnstableApiUsage")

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

import com.buzbuz.gradle.convention.extensions.fDroid

plugins {
    alias(libs.plugins.buzbuz.androidLibrary)
    alias(libs.plugins.buzbuz.androidLocalTest)
    alias(libs.plugins.buzbuz.flavour)
    alias(libs.plugins.buzbuz.sourceDownload)
}

sourceDownload {
    projects {
        register("openCv") {
            projectAccount = "opencv"
            projectName = "opencv"
            projectVersion = libs.versions.openCv.get()

            unzipPath = File("src/release/opencv")
            requiredForTask = "configureCMakeRelease"
        }
    }
}

android {
    namespace = "com.buzbuz.smartautoclicker.core.detection"

    defaultConfig {
        externalNativeBuild {
            cmake {

            }
        }
    }

    buildTypes {
        debug {
            externalNativeBuild {
                cmake {
                    arguments.addAll(
                        listOf("-DCMAKE_BUILD_TYPE=Debug")
                    )
                }
            }
        }

        release {
            externalNativeBuild {
                cmake {
                    arguments.addAll(
                        listOf(
                            "-DANDROID_SDK_ROOT=${project.androidComponents.sdkComponents.sdkDirectory}",
                            "-DCMAKE_BUILD_TYPE=Release",
                            "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
                            "-DOPENCV_ENABLE_NONFREE=OFF",
                            "-DBUILD_opencv_ittnotify=OFF",
                            "-DBUILD_ITT=OFF",
                            // Turning this off looks like free speed -- it re-enables OpenCV's
                            // dispatched SIMD code paths, which the build info confirms do get
                            // generated (SSE4_1 through AVX512_SKX). It was measured on the target
                            // and it is not worth it:
                            //
                            //   template matching, 960x540 screen, 60x60 condition, x86_64 device,
                            //   runs interleaved to keep VM noise from being read as a result:
                            //     this flag ON  : 24.2 / 23.3 / 24.9 ms per frame
                            //     this flag OFF : 22.4 / 26.3 / 25.2 ms per frame
                            //   -- the two overlap, there is no difference to measure. A single
                            //   run of each had suggested a 20% gain; that was noise.
                            //
                            //   The cost is real though: the dispatched code adds 8.2 MB of native
                            //   library across the four ABIs, x86_64 worst at x1.57. Cutting the
                            //   dispatch list down to SSE4_1..AVX2 gave back only 2% of that, so
                            //   there is no middle ground worth taking either.
                            //
                            // Worth re-measuring on a real ARM device, which this project does not
                            // primarily target, before touching it again.
                            "-DCV_DISABLE_OPTIMIZATION=ON",
                            "-DWITH_CUDA=OFF",
                            "-DWITH_OPENCL=OFF",
                            "-DWITH_OPENCLAMDFFT=OFF",
                            "-DWITH_OPENCLAMDBLAS=OFF",
                            "-DWITH_VA_INTEL=OFF",
                            "-DENABLE_SSE=OFF",
                            "-DENABLE_SSE2=OFF",
                            "-DBUILD_TESTING=OFF",
                            "-DBUILD_PERF_TESTS=OFF",
                            "-DBUILD_TESTS=OFF",
                            "-DBUILD_EXAMPLES=OFF",
                            "-DBUILD_DOCS=OFF",
                            "-DBUILD_opencv_apps=OFF",
                            "-DWITH_1394=OFF",
                            "-DWITH_ARITH_DEC=OFF",
                            "-DWITH_ARITH_ENC=OFF",
                            "-DWITH_CUBLAS=OFF",
                            "-DWITH_CUFFT=OFF",
                            "-DWITH_FFMPEG=OFF",
                            "-DWITH_GDAL=OFF",
                            "-DWITH_GSTREAMER=OFF",
                            "-DWITH_GTK=OFF",
                            "-DWITH_HALIDE=OFF",
                            "-DWITH_JASPER=OFF",
                            "-DWITH_NVCUVID=OFF",
                            "-DWITH_OPENEXR=OFF",
                            "-DWITH_PROTOBUF=OFF",
                            // Left off with the rest: enabling it did give OpenCV a real thread pool
                            // (build info goes from "none" to "pthreads", 1 thread to 2), and it
                            // still made no measurable difference to matching time. See the note on
                            // CV_DISABLE_OPTIMIZATION above.
                            "-DWITH_PTHREADS_PF=OFF",
                            "-DWITH_QUIRC=OFF",
                            "-DWITH_V4L=OFF",
                            "-DWITH_WEBP=OFF",
                            "-DBUILD_LIST=core,imgproc",
                            "-DBUILD_JAVA=OFF",
                            "-DBUILD_ANDROID_EXAMPLES=OFF",
                            "-DBUILD_ANDROID_PROJECTS=OFF",
                            "-DBUILD_SHARED_LIBS=ON"
                        )
                    )
                }
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = File("src/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    productFlavors {
        fDroid {
            externalNativeBuild.cmake.arguments.addAll(
                listOf("-DWITH_BUILD_ID=OFF")
            )
        }
    }
}

dependencies {
    implementation(libs.androidx.annotation)
    implementation(project(":core:common:base"))
}
