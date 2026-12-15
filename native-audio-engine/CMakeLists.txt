cmake_minimum_required(VERSION 3.22.1)
project(echovault_native LANGUAGES CXX C)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

if(ANDROID)
    option(ECHOVAULT_BUILD_TESTS "Build host unit tests" OFF)
else()
    option(ECHOVAULT_BUILD_TESTS "Build host unit tests" ON)
endif()

option(ECHOVAULT_USE_SYSTEM_OPUS "Use system libopus via pkg-config on host" ON)
option(ECHOVAULT_REQUIRE_OPUS "Fail configuration if libopus cannot be resolved" OFF)

set(ECHOVAULT_HAS_OPUS 0)
set(ECHOVAULT_OPUS_TARGET "")

set(OPUS_SUBMODULE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../third_party/opus")
if(EXISTS "${OPUS_SUBMODULE_DIR}/CMakeLists.txt")
    set(OPUS_BUILD_PROGRAMS OFF CACHE BOOL "" FORCE)
    set(OPUS_BUILD_TESTING OFF CACHE BOOL "" FORCE)
    set(OPUS_BUILD_SHARED_LIBRARY OFF CACHE BOOL "" FORCE)
    set(OPUS_INSTALL_PKG_CONFIG_MODULE OFF CACHE BOOL "" FORCE)
    set(OPUS_INSTALL_CMAKE_CONFIG_MODULE OFF CACHE BOOL "" FORCE)
    # Prevent Opus CMakeLists from registering unbuilt test_opus_* CTest targets via BUILD_TESTING.
    set(_ev_saved_build_testing "${BUILD_TESTING}")
    set(BUILD_TESTING OFF)
    add_subdirectory("${OPUS_SUBMODULE_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/opus-build" EXCLUDE_FROM_ALL)
    set(BUILD_TESTING "${_ev_saved_build_testing}")
    # Keep libopus performant and silence its unoptimized-build pragma even in Android Debug APKs.
    target_compile_options(opus PRIVATE -O2)
    set(ECHOVAULT_HAS_OPUS 1)
    set(ECHOVAULT_OPUS_TARGET opus)
    message(STATUS "EchoVault: Using third_party/opus submodule")
elseif(NOT ANDROID AND ECHOVAULT_USE_SYSTEM_OPUS)
    find_package(PkgConfig QUIET)
    if(PkgConfig_FOUND)
        pkg_check_modules(OPUS QUIET IMPORTED_TARGET opus)
        if(OPUS_FOUND)
            set(ECHOVAULT_HAS_OPUS 1)
            set(ECHOVAULT_OPUS_TARGET PkgConfig::OPUS)
            message(STATUS "EchoVault: Using host system libopus (${OPUS_VERSION})")
        endif()
    endif()
endif()

if(NOT ECHOVAULT_HAS_OPUS AND ECHOVAULT_REQUIRE_OPUS)
    message(FATAL_ERROR "EchoVault: libopus is required (initialize third_party/opus or install system opus).")
elseif(NOT ECHOVAULT_HAS_OPUS)
    message(STATUS "EchoVault: libopus not bundled yet; building with StubOpusEncoder behind IOpusEncoder")
endif()

add_library(echovault_file_io STATIC platform/segment_file.cpp)
target_include_directories(echovault_file_io PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/include/echovault")
target_compile_options(echovault_file_io PRIVATE -Wall -Wextra -Wpedantic
    $<$<NOT:$<BOOL:${ANDROID}>>:-Werror>)

set(FVAD_ARCHIVE "${CMAKE_CURRENT_SOURCE_DIR}/../third_party/libfvad/source.tar.gz")
set(FVAD_DEFAULT OFF)
if(EXISTS "${FVAD_ARCHIVE}")
    set(FVAD_DEFAULT ON)
endif()
option(ECHOVAULT_ENABLE_FVAD "Use WebRTC voice detection" ${FVAD_DEFAULT})
if(ECHOVAULT_ENABLE_FVAD)
    set(FVAD_REV "532ab666c20d3cfda38bca63abbb0f152706c369")
    set(FVAD_DIR "${CMAKE_CURRENT_BINARY_DIR}/libfvad-${FVAD_REV}")
    file(SHA256 "${FVAD_ARCHIVE}" FVAD_SHA)
    if(NOT FVAD_SHA STREQUAL "bf639e4a5bc37b1c90e047c42524e80a1d0cecadeb6e0a61a33580fca22a00ab")
        message(FATAL_ERROR "Invalid libfvad archive")
    endif()
    file(ARCHIVE_EXTRACT INPUT "${FVAD_ARCHIVE}" DESTINATION "${CMAKE_CURRENT_BINARY_DIR}")
    add_subdirectory("${FVAD_DIR}/src" fvad-build EXCLUDE_FROM_ALL)
    target_compile_options(fvad PRIVATE -Os)
endif()

add_library(echovault_dsp STATIC
    src/soft_agc.cpp
    src/biquad_hpf.cpp
    src/energy_gate.cpp
    src/silero_vad.cpp
    src/ring_buffer.cpp
    src/ram_flashback_ring.cpp
    src/opus_encoder.cpp
    src/ogg_opus_muxer.cpp
    src/audio_pipeline.cpp
)

set_source_files_properties(src/silero_vad.cpp PROPERTIES COMPILE_OPTIONS "-O3")
target_include_directories(echovault_dsp
    PUBLIC
        "${CMAKE_CURRENT_SOURCE_DIR}/include"
)

target_compile_definitions(echovault_dsp
    PUBLIC
        ECHOVAULT_HAS_OPUS=${ECHOVAULT_HAS_OPUS}
)

target_compile_options(echovault_dsp
    PRIVATE
        -Wall
        -Wextra
        -Wpedantic
        $<$<BOOL:${ANDROID}>:-Os -ffunction-sections -fdata-sections>
        $<$<NOT:$<BOOL:${ANDROID}>>:-Werror>
)

target_link_libraries(echovault_dsp PRIVATE echovault_file_io)
target_compile_definitions(echovault_dsp PUBLIC ECHOVAULT_ENABLE_FVAD=$<BOOL:${ECHOVAULT_ENABLE_FVAD}>)
if(ECHOVAULT_ENABLE_FVAD)
    target_link_libraries(echovault_dsp PRIVATE fvad)
endif()

if(ECHOVAULT_HAS_OPUS)
    target_link_libraries(echovault_dsp PRIVATE ${ECHOVAULT_OPUS_TARGET})
endif()

if(ANDROID)
    find_library(ANDROID_LOG_LIB log REQUIRED)

    add_library(echovault_jni SHARED
        jni/jni_bridge.cpp
        jni/cpu_affinity.cpp
    )

    target_link_libraries(echovault_jni
        PRIVATE
            echovault_dsp
            ${ECHOVAULT_OPUS_TARGET}
            ${ANDROID_LOG_LIB}
    )

    target_compile_options(echovault_jni
        PRIVATE
            -Wall
            -Wextra
            -Wpedantic
            -Os
            -fvisibility=hidden
            -ffunction-sections
            -fdata-sections
    )

    # Ensure 16KB ELF page-size compatibility on Android 15/16 devices
    target_link_options(echovault_jni
        PRIVATE
            "-Wl,--exclude-libs,ALL"
            "-Wl,--gc-sections"
            "-Wl,-z,max-page-size=16384"
    )
endif()

if(NOT ANDROID AND ECHOVAULT_BUILD_TESTS)
    enable_testing()

    add_executable(echovault_host_tests
        tests/dsp_pipeline_tests.cpp
    )

    target_link_libraries(echovault_host_tests
        PRIVATE
            echovault_dsp
    )

    if(ECHOVAULT_HAS_OPUS)
        target_link_libraries(echovault_host_tests PRIVATE ${ECHOVAULT_OPUS_TARGET})
    endif()

    target_compile_options(echovault_host_tests
        PRIVATE
            -Wall
            -Wextra
            -Wpedantic
            -Werror
    )

    if(ECHOVAULT_ENABLE_FVAD)
        target_compile_definitions(echovault_host_tests PRIVATE FVAD_SAMPLE="${FVAD_DIR}/tests/data/audio_tiny16.wav")
    endif()
    add_test(NAME echovault_dsp_host_tests COMMAND echovault_host_tests)
endif()

if(ANDROID)
    add_library(echovault_search SHARED jni/search.cpp jni/vec_distance.c)
    target_include_directories(echovault_search SYSTEM PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../.gradle/search")
    target_compile_options(echovault_search PRIVATE -fvisibility=hidden -ffunction-sections -fdata-sections -O2
        $<$<COMPILE_LANGUAGE:CXX>:-Wall;-Wextra;-Wpedantic>)
    target_link_libraries(echovault_search PRIVATE dl)
    target_link_options(echovault_search PRIVATE "-Wl,--gc-sections" "-Wl,-z,max-page-size=16384")
endif()

if(ANDROID)
    foreach(flag BUILD_SHARED_LIBS LLAMA_BUILD_COMMON LLAMA_BUILD_EXAMPLES LLAMA_BUILD_SERVER
        LLAMA_BUILD_TESTS GGML_OPENMP GGML_NATIVE GGML_LLAMAFILE GGML_AVX GGML_AVX2 GGML_FMA GGML_F16C)
        set(${flag} OFF CACHE BOOL "" FORCE)
    endforeach()
    add_compile_options(-O2 -fvisibility=hidden -ffunction-sections -fdata-sections)
    add_subdirectory("${CMAKE_CURRENT_SOURCE_DIR}/../.gradle/search/llama" llm EXCLUDE_FROM_ALL)
    add_library(echovault_llm SHARED jni/llm.cpp)
    target_link_libraries(echovault_llm PRIVATE llama log)
    target_link_options(echovault_llm PRIVATE "-Wl,--exclude-libs,ALL" "-Wl,--gc-sections" "-Wl,-z,max-page-size=16384")
endif()
