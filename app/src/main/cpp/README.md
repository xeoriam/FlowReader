# Native espeak-ng (text → IPA phonemes for the neural voices)

`libespeak-ng.so` is the native half of the neural-voice G2P frontend.
The Kotlin side is `com.flowreader.app.tts.EspeakNgPhonemizer`
(`System.loadLibrary("espeak-ng")`); the two JNI functions it declares
are implemented in `espeak_jni.c` in this directory.

## What is bundled

- **Library: espeak-ng 1.52.0** (tag `1.52.0`, commit
  `4870adfa25b1a32b4361592f1be8a40337c58d6c`), trimmed to the subset
  needed for text → phonemes: no pcaudiolib (no audio output), no
  sonic, no mbrola, no klatt, no speech-player, no async queue.
  Sources are vendored under `espeak-ng/` (see "Vendored sources").
- **Language data: `app/src/main/assets/espeak-ng-data/`** (~2.4 MB,
  10 files): base phoneme tables (`phontab`, `phonindex`, `phondata`,
  `phondata-manifest`, `intonations`) + `en_dict` + `cmn_dict` +
  voice definitions `lang/gmw/en`, `lang/gmw/en-US`, `lang/sit/cmn`.
  Only English and Mandarin are included; every other language was
  left out to keep the APK small. The data is compiled from the
  1.52.0 sources (same version as the library — the data format is
  version-sensitive), unpacked to
  `filesDir/neural-voices/espeak-ng-data` on first use by
  `EspeakNgPhonemizer`.

## How the pieces were built (2026-12-07)

Host build (this VM, NDK 26.3.11579264 for the Android part):

1. `git clone --depth 1 --branch 1.52.0 https://github.com/espeak-ng/espeak-ng.git`
2. Host build with the repo's own CMake, all optional components off,
   to get the `espeak-ng` CLI that compiles the data:
   `cmake -S espeak-ng -B build -DUSE_LIBSONIC=OFF -DUSE_LIBPCAUDIO=OFF
   -DUSE_MBROLA=OFF -DUSE_KLATT=OFF -DUSE_SPEECHPLAYER=OFF -DUSE_ASYNC=OFF`
   then `make espeak-ng-bin`, then the data file targets
   (`intonations`, `phontab`, `phonindex`, `phondata`,
   `phondata-manifest`, `en_dict`, `cmn_dict`).
3. Android `.so` per ABI with this directory's `CMakeLists.txt`:
   `cmake -S app/src/main/cpp -B /tmp/espeak-android-<abi>
   -DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake
   -DANDROID_ABI=<abi> -DANDROID_PLATFORM=android-26
   -DCMAKE_BUILD_TYPE=Release && cmake --build /tmp/espeak-android-<abi>`
   Strip the debug info before committing (the NDK build emits DWARF
   sections): `$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip
   libespeak-ng.so`. The built `libespeak-ng.so` is committed under
   `app/src/main/jniLibs/<abi>/` (arm64-v8a 445,152 B; armeabi-v7a
   329,808 B; x86 461,372 B; x86_64 471,200 B, all stripped).
4. The trimmed data directory was verified host-side before packaging:
   the same JNI logic (init + `SetVoiceByName` + `TextToPhonemes`
   loop, flags `IPA | TIE | (0x0361 << 8)`) phonemizes
   "Hello world. This is a test." → `həlˈo͡ʊ wˈɜːld ðɪs ɪz ɐ tˈɛst`
   and "你好世界，今天天气很好。" → `ni2χˈɑ͡u2 s.ˈi.5 …` — the exact
   shape Kokoro's tokenizer and Piper's phoneme map expect.

## JNI contract (do not drift from this)

- `nativeInit(dataPath: String): Boolean` — `espeak_Initialize(
  AUDIO_OUTPUT_SYNCHRONOUS, 0, dataPath, espeakINITIALIZE_DONT_EXIT)`.
  `DONT_EXIT` is load-bearing: without it a failed init calls
  `exit(1)` and kills the app process. `dataPath` is the
  `espeak-ng-data` directory itself; the library also accepts its
  parent. Success is verified with `espeak_SetVoiceByName("en-us")`.
- `nativePhonemize(text, voice): String?` — `espeak_SetVoiceByName`
  per call, then `espeak_TextToPhonemes` in a loop with
  `espeakCHARS_UTF8` and `espeakPHONEMES_IPA | espeakPHONEMES_TIE |
  (0x0361 << 8)`. There is no `espeakPHONEMES_SHOW_STRESS` macro in
  1.52.0; stress marks (ˈ/ˌ) come free with IPA mode. Clauses are
  joined with a single space. All native calls are serialised with a
  mutex (espeak-ng keeps global translator state).
- The same call is what Piper's phonemizer makes (it uses the
  `…WithTerminator` variant from rhasspy's espeak-ng fork, same
  phoneme string) and what kokoroxide's espeak frontend does.
  The espeak-ng CLI's `--ipa` output is NOT the reference: it goes
  through the full synthesis path and can render tone sandhi
  differently (e.g. `niɜ` vs `ni2` for 你好).

## Why the .so is prebuilt instead of Gradle-built

`app/src/main/jniLibs/<abi>/libespeak-ng.so` is packaged by AGP
as-is, so CI needs no NDK (the workflow installs only the SDK).
Do NOT add an `externalNativeBuild` block for this CMakeLists while
the prebuilt `.so` files are in `jniLibs/` — Gradle would produce a
second `libespeak-ng.so` and the packaging step would conflict.
If the prebuilts are ever removed, this CMakeLists is a standard
project that `externalNativeBuild` can point at directly.

## Vendored sources

`espeak-ng/` is a trimmed copy of the 1.52.0 tree: the 27
`src/libespeak-ng/*.c` files the no-options library needs, all
`src/libespeak-ng/*.h`, the public headers
`src/include/espeak-ng/*.h` + `src/include/compat/*`, the 6
`src/ucd-tools/src/*.c` files + `ucd.h`, and the licences
(`COPYING.GPLv3`, `COPYING.UCD`). espeak-ng is GPL-3.0 licensed; the
vendored files keep their original copyright headers, and the
licence texts are kept here. If the app is distributed, the GPL
notice/licence obligations for this bundled library apply — flag
with the maintainer before a public release.

## Still to confirm on a real device

- `libespeak-ng.so` loads on the phone and `nativeInit` succeeds
  with the unpacked assets (host-side the same code is verified,
  but the APK asset path + `ActivityThread` context lookup can
  only be proven on device).
- A trial sentence phonemizes correctly in the app (the Voice
  panel diagnostics line reports the neural engine ready, and a
  Chinese + an English trial actually speak through Kokoro/Piper).
