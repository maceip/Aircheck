cmake_minimum_required(VERSION 3.22.1)
project(voicestudio_audio_edl LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

add_library(voicestudio_edl_core STATIC
    edl_player.cc
)

set_target_properties(voicestudio_edl_core PROPERTIES
    POSITION_INDEPENDENT_CODE ON
)

target_include_directories(voicestudio_edl_core
    PUBLIC
        ${CMAKE_CURRENT_SOURCE_DIR}/include
)

target_compile_options(voicestudio_edl_core PRIVATE
    -Wall
    -Wextra
)

if(ANDROID AND CMAKE_ANDROID_ARCH_ABI STREQUAL "arm64-v8a")
    target_compile_options(voicestudio_edl_core PRIVATE
        -march=armv9-a+simd+fp16
    )
endif()

if(ANDROID)
    find_package(oboe QUIET CONFIG)
    if(NOT TARGET oboe::oboe AND DEFINED OBOE_PREFAB_DIR AND EXISTS "${OBOE_PREFAB_DIR}/libs/android.${CMAKE_ANDROID_ARCH_ABI}/liboboe.so")
        add_library(oboe::oboe SHARED IMPORTED)
        set_target_properties(oboe::oboe PROPERTIES
            IMPORTED_LOCATION "${OBOE_PREFAB_DIR}/libs/android.${CMAKE_ANDROID_ARCH_ABI}/liboboe.so"
            INTERFACE_INCLUDE_DIRECTORIES "${OBOE_PREFAB_DIR}/include"
        )
    endif()
    if(NOT TARGET oboe::oboe)
        message(FATAL_ERROR "Could not locate oboe::oboe via Prefab or OBOE_PREFAB_DIR=${OBOE_PREFAB_DIR}")
    endif()
    find_library(log-lib log)

    target_link_libraries(voicestudio_edl_core
        PUBLIC
            oboe::oboe
            ${log-lib}
    )

    add_library(voicestudio_edl SHARED
        edl_jni.cc
    )

    target_include_directories(voicestudio_edl
        PUBLIC
            ${CMAKE_CURRENT_SOURCE_DIR}/include
    )

    target_compile_options(voicestudio_edl PRIVATE
        -Wall
        -Wextra
    )

    if(CMAKE_ANDROID_ARCH_ABI STREQUAL "arm64-v8a")
        target_compile_options(voicestudio_edl PRIVATE
            -march=armv9-a+simd+fp16
        )
    endif()

    target_link_libraries(voicestudio_edl
        PRIVATE
            voicestudio_edl_core
            oboe::oboe
            ${log-lib}
    )

    # Android 17 16 KB ELF LOAD segment alignment mandate
    target_link_options(voicestudio_edl PRIVATE
        "-Wl,-z,max-page-size=16384"
    )
else()
    find_package(Threads REQUIRED)
    target_link_libraries(voicestudio_edl_core
        PUBLIC
            Threads::Threads
    )

    include(CTest)
    if(BUILD_TESTING)
        add_executable(EdlGlitchTest
            tests/EdlGlitchTest.cc
        )
        target_link_libraries(EdlGlitchTest
            PRIVATE
                voicestudio_edl_core
                Threads::Threads
        )
        target_compile_options(EdlGlitchTest PRIVATE
            -Wall
            -Wextra
        )
        add_test(NAME EdlGlitchTest COMMAND EdlGlitchTest)
    endif()
endif()
