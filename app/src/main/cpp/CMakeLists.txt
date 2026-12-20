cmake_minimum_required(VERSION 3.22.1)
project(voiceshift LANGUAGES C CXX)

set(SOUNDTOUCH_DIR "${CMAKE_CURRENT_SOURCE_DIR}/soundtouch")

set(SOUNDTOUCH_SOURCES
    ${SOUNDTOUCH_DIR}/source/SoundTouch/AAFilter.cpp
    ${SOUNDTOUCH_DIR}/source/SoundTouch/BPMDetect.cpp
    ${SOUNDTOUCH_DIR}/source/SoundTouch/cpu_detect_x86.cpp
    ${SOUNDTOUCH_DIR}/source/SoundTouch/FIFOSampleBuffer.cpp
    ${SOUNDTOUCH_DIR}/source/SoundTouch/FIRFilter.cpp
    ${SOUNDTOUCH_DIR}/source/SoundTouch/InterpolateCubic.cpp
    ${SOUNDTOUCH_DIR}/source/SoundTouch/InterpolateLinear.cpp
    ${SOUNDTOUCH_DIR}/source/SoundTouch/InterpolateShannon.cpp
    ${SOUNDTOUCH_DIR}/source/SoundTouch/mmx_optimized.cpp
    ${SOUNDTOUCH_DIR}/source/SoundTouch/PeakFinder.cpp
    ${SOUNDTOUCH_DIR}/source/SoundTouch/RateTransposer.cpp
    ${SOUNDTOUCH_DIR}/source/SoundTouch/SoundTouch.cpp
    ${SOUNDTOUCH_DIR}/source/SoundTouch/sse_optimized.cpp
    ${SOUNDTOUCH_DIR}/source/SoundTouch/TDStretch.cpp
)

add_library(voiceshift SHARED
    audio_engine.cpp
    jni_bridge.cpp
    ${SOUNDTOUCH_SOURCES}
)

target_include_directories(voiceshift PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}
    ${SOUNDTOUCH_DIR}/include
)

# Use integer-independent float samples for clean cross-ABI processing.
target_compile_definitions(voiceshift PRIVATE
    SOUNDTOUCH_FLOAT_SAMPLES=1
    ST_NO_EXCEPTION_HANDLING=1
)

target_compile_options(voiceshift PRIVATE
    -std=c++17
    -O3
    -ffast-math
    -fvisibility=hidden
)

find_library(log-lib log)

target_link_libraries(voiceshift
    ${log-lib}
)
