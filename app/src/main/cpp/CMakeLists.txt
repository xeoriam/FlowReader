# FlowReader native espeak-ng (1.52.0) + JNI bridge.
#
# Builds libespeak-ng.so, the native library loaded by
# com.flowreader.app.tts.EspeakNgPhonemizer (System.loadLibrary("espeak-ng")).
# It contains the espeak-ng translator (vendored sources under
# espeak-ng/, trimmed to the no-audio subset: no pcaudiolib, no sonic,
# no mbrola, no klatt, no speech-player, no async queue -- text to
# phonemes only) plus the JNI bridge in espeak_jni.c.
#
# Two ways to build:
# 1. Standalone (how the .so files in app/src/main/jniLibs/ were made):
#      cmake -S app/src/main/cpp -B /tmp/espeak-android-<abi> \
#        -DCMAKE_TOOLCHAIN_FILE=$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake \
#        -DANDROID_ABI=<abi> -DANDROID_PLATFORM=android-26 \
#        -DCMAKE_BUILD_TYPE=Release
#      cmake --build /tmp/espeak-android-<abi>
#    The resulting libespeak-ng.so goes to app/src/main/jniLibs/<abi>/.
#    The APK then needs no NDK at Gradle time (CI builds without one).
# 2. From Gradle (not currently wired): add an externalNativeBuild block
#    pointing at this file. Do NOT wire it while the prebuilt .so files
#    are in jniLibs -- Gradle would package two libespeak-ng.so copies.
#
# The espeak-ng-data directory (phoneme tables + en/cmn dictionaries and
# voices) is shipped separately as app assets (app/src/main/assets/
# espeak-ng-data/) and unpacked to filesDir/neural-voices/espeak-ng-data
# on first use; see EspeakNgPhonemizer.

cmake_minimum_required(VERSION 3.18)

project(flowreader-espeak-ng C)

# --- espeak-ng library sources (subset of upstream
# src/libespeak-ng/CMakeLists.txt with every optional component off) ---
set(ESPEAK_NG_LIB_SOURCES
    espeak-ng/src/libespeak-ng/common.c
    espeak-ng/src/libespeak-ng/mnemonics.c
    espeak-ng/src/libespeak-ng/error.c
    espeak-ng/src/libespeak-ng/ieee80.c
    espeak-ng/src/libespeak-ng/compiledata.c
    espeak-ng/src/libespeak-ng/compiledict.c
    espeak-ng/src/libespeak-ng/dictionary.c
    espeak-ng/src/libespeak-ng/encoding.c
    espeak-ng/src/libespeak-ng/intonation.c
    espeak-ng/src/libespeak-ng/langopts.c
    espeak-ng/src/libespeak-ng/numbers.c
    espeak-ng/src/libespeak-ng/phoneme.c
    espeak-ng/src/libespeak-ng/phonemelist.c
    espeak-ng/src/libespeak-ng/readclause.c
    espeak-ng/src/libespeak-ng/setlengths.c
    espeak-ng/src/libespeak-ng/soundicon.c
    espeak-ng/src/libespeak-ng/spect.c
    espeak-ng/src/libespeak-ng/ssml.c
    espeak-ng/src/libespeak-ng/synthdata.c
    espeak-ng/src/libespeak-ng/synthesize.c
    espeak-ng/src/libespeak-ng/tr_languages.c
    espeak-ng/src/libespeak-ng/translate.c
    espeak-ng/src/libespeak-ng/translateword.c
    espeak-ng/src/libespeak-ng/voices.c
    espeak-ng/src/libespeak-ng/wavegen.c
    espeak-ng/src/libespeak-ng/speech.c
    espeak-ng/src/libespeak-ng/espeak_api.c
)

# --- ucd (Unicode data used by the translator) ---
set(UCD_SOURCES
    espeak-ng/src/ucd-tools/src/case.c
    espeak-ng/src/ucd-tools/src/categories.c
    espeak-ng/src/ucd-tools/src/ctype.c
    espeak-ng/src/ucd-tools/src/proplist.c
    espeak-ng/src/ucd-tools/src/scripts.c
    espeak-ng/src/ucd-tools/src/tostring.c
)

add_library(espeak-ng SHARED
    ${ESPEAK_NG_LIB_SOURCES}
    ${UCD_SOURCES}
    espeak_jni.c
)

target_include_directories(espeak-ng PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}                 # config.h
    espeak-ng/src/include                       # <espeak-ng/speak_lib.h>
    espeak-ng/src/include/compat                # MSVC shims (no-ops here)
    espeak-ng/src/libespeak-ng                  # internal headers
    espeak-ng/src/ucd-tools/src/include         # <ucd/ucd.h>
)

target_compile_definitions(espeak-ng PRIVATE
    LIBESPEAK_NG_EXPORT=1
    # Fallback data path, only used when nativeInit is called with NULL
    # (it never is -- the Kotlin side always passes a path). Points at
    # the app's own files dir, the parent of espeak-ng-data.
    "PATH_ESPEAK_DATA=\"/data/data/com.flowreader.app/files/neural-voices\""
)

if (NOT MSVC)
    target_compile_options(espeak-ng PRIVATE
        "-fPIC"
        "-fvisibility=hidden"
        "-fno-exceptions"
        "-fwrapv"
        "-Wunused-parameter"
        "-Wunused"
        "-Wuninitialized"
        "-Wreturn-type"
        "-Wmissing-prototypes"
        "-Wint-conversion"
    )
endif()

find_library(ANDROID_LOG_LIB log)
target_link_libraries(espeak-ng PRIVATE
    m
    ${ANDROID_LOG_LIB}
)
