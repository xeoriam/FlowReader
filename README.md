# FlowReader — Native Android App (Scaffold)

Native Android (Kotlin + Jetpack Compose) rebuild of FlowReader.
This is the **scaffold**: app shell, theme, navigation, placeholder
Home/Reader screens, data/service stubs, resources, and CI. The real
reader UI is built on top of this by the implementing agent.

- Package: `com.flowreader.app` · App name: FlowReader
- minSdk 26 · targetSdk 34 · compileSdk 34 · Kotlin 2.0.21 · AGP 8.7.3
- Gradle 8.13 (wrapper) · JDK 17 · Compose BOM 2024.09.00
- Single Activity (`MainActivity`) + Navigation Compose
- ViewModel + StateFlow ready; Room + DataStore Preferences + Media3
  ExoPlayer dependencies wired in.

## Build (local, this VM)

```sh
export JAVA_HOME=$HOME/jdk17 ANDROID_HOME=$HOME/Android/sdk
./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

**This VM needs the local MITM proxy running** (see below), otherwise
Gradle downloads hang. The proxy is currently running and
`~/.gradle/gradle.properties` already points Gradle at it. If the VM
restarts, restart the proxy and confirm the properties file:

```sh
python3 ~/.gradle/mitm/mitm_proxy.py   # listens on 127.0.0.1:18080
# ~/.gradle/gradle.properties must contain:
#   systemProp.http.proxyHost=127.0.0.1
#   systemProp.http.proxyPort=18080
#   systemProp.https.proxyHost=127.0.0.1
#   systemProp.https.proxyPort=18080
#   systemProp.http.nonProxyHosts=localhost|127.0.0.1
#   systemProp.https.nonProxyHosts=localhost|127.0.0.1
```

(Original egress-proxy settings are backed up at
`~/.gradle/gradle.properties.orig`.)

Why the proxy exists: the egress proxy MITMs TLS and stalls handshakes
from clients that offer no ALPN extension (OpenJDK, Python ssl). curl
works because it offers ALPN. The local proxy terminates TLS from
Gradle with a per-host cert signed by a local CA (trusted by
`~/jdk17/lib/security/cacerts`) and re-encrypts upstream offering
`ALPN http/1.1`. It also strips Cloudflare's `__cf_bm` cookie (replaying
it makes Maven Central tarpit requests) and forces `Connection: close`
(reused keep-alive connections to Maven Central hang). Details and the
proxy source: `~/.gradle/mitm/mitm_proxy.py` (with a full header comment).

JDK: Temurin 17.0.21.1 at `~/jdk17` (installed here because the system
JDK was lost in a VM restart; `~/jdk17` survives restarts, `/usr` does
not). Its cacerts trusts the egress CA (`hatch-egress-ca`) and the local
MITM CA (`flowreader-local-mitm`).

Also note: `localhost` resolves to `::1` first on this VM, which breaks
Gradle's daemon connection — builds pass
`-Djava.net.preferIPv4Stack=true` (in `JAVA_TOOL_OPTIONS` when invoking
Gradle, and in `gradle.properties` `org.gradle.jvmargs` for the daemon).

## CI

`.github/workflows/android.yml` builds the debug APK on push to `main`
(checkout → JDK 17 → setup-android → `./gradlew assembleDebug` →
upload `app-debug.apk` artifact). GitHub runners have direct internet,
so they need no proxy. Do NOT push from this VM without being asked.

## Project layout

```
app/src/main/
  AndroidManifest.xml            # single MainActivity (exported, launcher,
                                 # NO orientation lock — portrait + landscape),
                                 # PlaybackService stub (foregroundServiceType
                                 # mediaPlayback), usesCleartextTraffic=false
  kotlin/com/flowreader/app/
    MainActivity.kt              # setContent { FlowReaderTheme { AppNavHost() } }
    FlowReaderApp.kt             # Application stub
    navigation/AppNavHost.kt     # routes: "home", "reader"
    ui/theme/Color.kt Theme.kt Type.kt   # preview palette:
                                 #  white bg, orange #FF7A45, soft bg #FFF3ED,
                                 #  night warm paper #F5EFE0
    ui/components/FlowReaderTopBar.kt    # shared top bar: back / title /
                                 #  fullscreen / settings (toast placeholders)
    ui/home/HomeScreen.kt        # PLACEHOLDER + HomeViewModel (StateFlow)
    ui/reader/ReaderScreen.kt    # PLACEHOLDER + ReaderViewModel (StateFlow)
    data/local/AppDatabase.kt    # Room stub (placeholder entity — replace)
    data/local/Preferences.kt    # DataStore keys: language, night_mode, ambience
    service/PlaybackService.kt   # stub Service; wire to MediaSessionService +
                                 #  ExoPlayer for ambience / lock-screen controls
  res/
    values/{colors,themes,strings}.xml   values-night/colors.xml
    drawable/splash_cat.png      # pixel-kitten art (also the launcher icon)
    mipmap-anydpi-v26/           # adaptive icon: splash cat on orange
    raw/                         # 14 allowed sounds ONLY (see below)
gradle/libs.versions.toml        # version catalog (AGP/Kotlin/Compose/Room/
                                 #  DataStore/Media3/...)
```

## Resources — what is bundled and what is NOT

`res/raw/` holds 14 mp3s copied from the web preview
(`flow-reader-clean-push/preview-app/assets/sounds/`, renamed
hyphens → underscores): 12 ambience tracks
(campfire, cave, city_night, desert_wind, dungeon, forest, night, ocean,
rain, rain_roof, river, wind) + `kitten_meow.mp3` + `window_creak.mp3`.
`res/drawable/splash_cat.png` is the preview's splash-cat art.

**NOT bundled, on purpose:** the v5.0 8-sound UI SFX set from
`static/sounds/sfx/` (click, page-chime, bookmark-pop, timer-chime,
chapter-done, jump-blip, error-thud, flow-tick) must NOT be built or
bundled. No `.docx` is bundled either.

## For the implementing agent

- Replace `ui/home/HomeScreen.kt` and `ui/reader/ReaderScreen.kt`
  (keep the `FlowReaderTopBar` — wire its fullscreen/settings/back
  buttons to the real actions; the toast placeholders are marked).
- Real entities go in `data/local/` (replace `PlaceholderEntity`,
  bump the DB version with a migration); settings flow through
  `Preferences.kt` + a settings ViewModel.
- Ambience: `service/PlaybackService.kt` → MediaSessionService +
  ExoPlayer, playing files from `res/raw/`; MediaSession is declared
  in the manifest already.
- Rotation: no orientation lock; the Activity recreates and ViewModels
  retain state — keep reading state in ViewModels, not in composables.
- Docs for this rebuild live in `docs/` (written by a parallel agent;
  do not delete or overwrite them).
