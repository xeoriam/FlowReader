/* Minimal espeak-ng build configuration for Android.
 *
 * Mirrors upstream's own Android config (espeak-ng 1.52.0
 * android/jni/include/config.h): only the package version is defined.
 * Everything optional is off:
 *   - no pcaudiolib (no audio output; we only need text -> phonemes),
 *   - no sonic, no mbrola, no klatt, no speech-player,
 *   - no async command queue (AUDIO_OUTPUT_SYNCHRONOUS only).
 * The translator, dictionaries and phoneme tables this needs are all in
 * the vendored sources below; see ../README.md.
 */
#ifndef ESPEAK_NG_CONFIG_H
#define ESPEAK_NG_CONFIG_H

#define HAVE_MKSTEMP 0
#define USE_ASYNC 0
#define USE_KLATT 0
#define USE_LIBPCAUDIO 0
#define USE_LIBSONIC 0
#define USE_MBROLA 0
#define USE_SPEECHPLAYER 0

#define PACKAGE_VERSION "1.52.0"

#endif /* ESPEAK_NG_CONFIG_H */
