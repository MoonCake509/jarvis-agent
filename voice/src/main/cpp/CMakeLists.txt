# Нативная часть офлайн-распознавания (блок 18, пункт 2): JNI-мост к tinyasr.
# Библиотека tinyasr собирается из исходников Rust скриптом scripts/build-tinyasr.ps1
# и кладётся в prebuilt/<ABI>/libtinyasr.a: в APK попадает только .so моста.
cmake_minimum_required(VERSION 3.22.1)
project(jarvis_asr C)

set(CPP_DIR ${CMAKE_CURRENT_SOURCE_DIR})
set(PREBUILT ${CPP_DIR}/prebuilt/${ANDROID_ABI}/libtinyasr.a)

if(NOT EXISTS ${PREBUILT})
    message(FATAL_ERROR
        "Нет ${PREBUILT}: собери библиотеку scripts/build-tinyasr.ps1 (Rust + NDK) для ${ANDROID_ABI}")
endif()

add_library(tinyasr STATIC IMPORTED)
set_target_properties(tinyasr PROPERTIES IMPORTED_LOCATION ${PREBUILT})

add_library(jarvis_asr SHARED tinyasr_jni.c)
target_include_directories(jarvis_asr PRIVATE ${CPP_DIR}/include)
target_link_libraries(jarvis_asr tinyasr log m dl unwind)
target_link_options(jarvis_asr PRIVATE -Wl,--exclude-libs,ALL)
