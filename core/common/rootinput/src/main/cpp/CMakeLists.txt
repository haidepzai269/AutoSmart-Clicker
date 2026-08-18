cmake_minimum_required(VERSION 3.22.1)

project(evdevd C)

#
# The daemon must be an executable (it is spawned through `su`), but only files
# matching lib*.so are packaged into the apk by AGP. Building it as an
# executable named libevdevd.so gets it packaged and, when the apk is installed
# with extracted native libraries, dropped into nativeLibraryDir with the exec
# bit already set. EvdevDaemon falls back to extracting it from the apk when the
# libraries are left compressed.
#
add_executable(evdevd evdevd.c)

set_target_properties(evdevd PROPERTIES
        PREFIX "lib"
        OUTPUT_NAME "evdevd"
        SUFFIX ".so")

target_compile_options(evdevd PRIVATE -Wall -Wextra -O2)
