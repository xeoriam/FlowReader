package com.flowreader.app.ui.reader

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Forest
import androidx.compose.material.icons.filled.LocationCity
import androidx.compose.material.icons.filled.Nightlight
import androidx.compose.material.icons.filled.Park
import androidx.compose.material.icons.filled.Roofing
import androidx.compose.material.icons.filled.Umbrella
import androidx.compose.material.icons.filled.Water
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.flowreader.app.FlowReaderApp
import com.flowreader.app.data.model.SleepMode
import com.flowreader.app.data.model.minutes
import com.flowreader.app.data.store.TtsLangMode
import com.flowreader.app.tts.DetectedLanguage
import com.flowreader.app.tts.EngineDownloader
import com.flowreader.app.tts.ReaderTts
import com.flowreader.app.ui.AppState
import com.flowreader.app.ui.FontChoice
import com.flowreader.app.ui.I18n
import com.flowreader.app.ui.components.LivelySlider
import com.flowreader.app.ui.components.PanelHeading
import com.flowreader.app.ui.components.PanelHint
import com.flowreader.app.ui.components.SegmentedControl
import com.flowreader.app.ui.components.StatusLine
import com.flowreader.app.ui.components.rememberUiSounds
import com.flowreader.app.ui.components.uiClick
import com.flowreader.app.ui.theme.AccentInk
import com.flowreader.app.ui.theme.Ink2
import com.flowreader.app.ui.theme.Ink3
import com.flowreader.app.ui.theme.InkText
import com.flowreader.app.ui.theme.LineColor
import com.flowreader.app.ui.theme.OrangeAccent
import com.flowreader.app.ui.theme.SoftBackground
import com.flowreader.app.ui.theme.Surface2
import com.flowreader.app.ui.theme.Surface3
import com.flowreader.app.ui.theme.toFontFamily
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------------------------------------------------------------------------
// Panel scrim — acceptance #10. ONE transparent full-screen layer behind
// EVERY panel (Sound / Voice / Font / Sleep / Nodes): tapping anywhere on
// it dismisses the panel and returns to the reader. It is rendered once,
// at the panel host, not once per panel — so no panel can ever miss it.
//
// WIRING (ReaderScreen.kt — the panel host, owned by the reader stream):
// inside the reader `Box(Modifier.weight(1f))`, as its LAST child (above
// the text list and the node rail, below the panel sheet, which is a later
// Column child and therefore stays on top):
//
//   if (state.panel != ReaderPanel.NONE) {
//       PanelScrim(onDismiss = { viewModel.closePanels() })
//   }
//
// Why the reader Box and not the whole screen: the top bar (back button)
// and the bottom dock (whose active chip is the panels' original close
// control) stay tappable — a screen-covering scrim would swallow those
// taps. The scrim covers the whole reading area, so while a panel is open
// the text cannot receive stray taps; once it closes, the scrim is gone
// and the text responds normally again. The panel sheet itself sits
// outside the scrim, so tapping inside the panel never dismisses it.
// ---------------------------------------------------------------------------

@Composable
fun PanelScrim(onDismiss: () -> Unit) {
    // No background on purpose: the scrim is transparent (the reader stays
    // visible behind the sheet), but clickable still consumes every tap
    // inside its bounds — that is what blocks stray taps on the text.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
    )
}

// ---------------------------------------------------------------------------
// Sound panel — 12 CC0 SpritePilot recordings (§5.1). Tiles toggle the
// selection state; actual ExoPlayer playback is the audio agent's wiring
// point (AmbiencePlayer) — see report.
// ---------------------------------------------------------------------------

data class AmbienceTrack(val id: String, val zh: String, val en: String, val icon: ImageVector)

val AMBIENCE_TRACKS = listOf(
    AmbienceTrack("rain", "雨声", "Rain", Icons.Filled.Umbrella),
    AmbienceTrack("ocean", "海浪", "Ocean waves", Icons.Filled.Waves),
    AmbienceTrack("campfire", "篝火", "Campfire", Icons.Filled.Whatshot),
    AmbienceTrack("wind", "风声", "Wind", Icons.Filled.Air),
    AmbienceTrack("forest", "林间鸟鸣", "Forest birds", Icons.Filled.Forest),
    AmbienceTrack("river", "溪流", "Stream", Icons.Filled.Water),
    AmbienceTrack("cave", "洞穴滴水", "Cave drips", Icons.Filled.WaterDrop),
    AmbienceTrack("night", "夏夜", "Summer night", Icons.Filled.Nightlight),
    AmbienceTrack("desert-wind", "荒漠风声", "Desert wind", Icons.Filled.WbSunny),
    AmbienceTrack("city-night", "城市夜晚", "City night", Icons.Filled.LocationCity),
    AmbienceTrack("dungeon", "地穴滴水", "Dungeon drips", Icons.Filled.WaterDrop),
    AmbienceTrack("rain-roof", "屋檐雨声", "Rain on eaves", Icons.Filled.Roofing),
)

@Composable
fun SoundPanel(lang: String) {
    val active by AppState.ambienceActive.collectAsStateWithLifecycle()
    val volume by AppState.ambienceVolume.collectAsStateWithLifecycle()
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = I18n.t("pn.sound.h", lang),
                fontSize = 14.sp, fontWeight = FontWeight.W800, color = InkText,
                modifier = Modifier.weight(1f),
            )
            Text(text = I18n.t("pn.sound.vol", lang), fontSize = 11.sp, color = Ink2)
            Spacer(Modifier.width(6.dp))
            Box(Modifier.width(110.dp)) {
                androidx.compose.material3.Slider(
                    value = volume,
                    onValueChange = { AppState.setAmbienceVolume(it) },
                    valueRange = 0f..1f,
                )
            }
            Text(
                text = "${(volume * 100).toInt()}%",
                fontSize = 11.sp, fontWeight = FontWeight.W800, color = OrangeAccent,
            )
        }
        Spacer(Modifier.height(8.dp))
        // v1.2 #6: static 3×4 rows sized to their content — the old
        // LazyVerticalGrid had a fixed 190 dp height inside the 460 dp
        // sheet, which both clipped the third row (~216 dp of tiles) and
        // left a large blank area below the tiles. Rows size to the
        // tallest tile, so the panel now ends right after the hint.
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AMBIENCE_TRACKS.chunked(4).forEach { rowTracks ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    rowTracks.forEach { track ->
                        AmbienceTile(
                            track = track,
                            on = active.contains(track.id),
                            lang = lang,
                            modifier = Modifier.weight(1f),
                            onToggle = {
                                AppState.toggleAmbience(track.id)
                                val n = AppState.ambienceActive.value.size
                                if (n == 0) AppState.toast("toast.ambience.off")
                                else AppState.toast("toast.ambience.n", lang, n)
                            },
                        )
                    }
                }
            }
        }
        PanelHint(I18n.t("pn.sound.hint", lang))
    }
}

/** One ambience tile: icon + name + "real recording" note. */
@Composable
private fun AmbienceTile(
    track: AmbienceTrack,
    on: Boolean,
    lang: String,
    modifier: Modifier = Modifier,
    onToggle: () -> Unit,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (on) SoftBackground else Surface2)
            .border(
                1.dp,
                if (on) OrangeAccent else LineColor,
                RoundedCornerShape(14.dp),
            )
            .uiClick { onToggle() }
            .padding(vertical = 9.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = track.icon,
            contentDescription = null,
            tint = if (on) AccentInk else InkText,
            modifier = Modifier.size(23.dp),
        )
        Text(
            text = if (lang == "en") track.en else track.zh,
            fontSize = 11.sp, fontWeight = FontWeight.W600,
            color = if (on) AccentInk else InkText,
            textAlign = TextAlign.Center,
        )
        Text(
            text = I18n.t("pn.sound.real", lang),
            fontSize = 9.sp, color = Ink3, textAlign = TextAlign.Center,
        )
    }
}

// ---------------------------------------------------------------------------
// Voice panel (§4.2). Acceptance v1.2 §1: both model downloads sat at 0%
// because huggingface.co is unreachable from the user's network — the
// official URLs are correct (verified 2026-12-07), so the downloader now
// shows a Connecting state, falls back to the hf-mirror.com mirror, and
// aborts stalled attempts instead of sitting at 0% (see EngineDownloader).
// System TTS init fails on this OPPO with code -1 (no engine
// installed/enabled); the panel offers the fix path (system TTS settings
// / install an engine) whenever that happens, in either engine branch.
// Neural speech is the primary path: espeak-ng is bundled and the
// ReaderTts → NeuralTtsEngine → Kokoro/Piper wiring is complete, so once
// a model is downloaded the trial buttons and narration use on-device
// neural synthesis first and only fall back to the system voice — the
// panel shows the live neural state and never claims it before it is true.
// ---------------------------------------------------------------------------

@Composable
fun VoicePanel(lang: String) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val readerTts = (appContext as FlowReaderApp).container.readerTts
    val downloader = remember { EngineDownloader.getInstance(appContext) }
    val engine by AppState.engine.collectAsStateWithLifecycle()
    val kokoro by AppState.kokoroVoice.collectAsStateWithLifecycle()
    val langMode by readerTts.langModeState.collectAsStateWithLifecycle()
    val diag by readerTts.diagnostics.collectAsStateWithLifecycle()
    val lastError by readerTts.lastError.collectAsStateWithLifecycle()
    val missingLang by readerTts.missingDataLanguage.collectAsStateWithLifecycle()
    val ttsStatus by readerTts.status.collectAsStateWithLifecycle()
    val dlStates by downloader.states.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val uiSounds = rememberUiSounds()
    val piperState =
        dlStates[EngineDownloader.EngineId.PIPER_ZH] ?: EngineDownloader.DownloadState.NotDownloaded
    val kokoroState =
        dlStates[EngineDownloader.EngineId.KOKORO_EN] ?: EngineDownloader.DownloadState.NotDownloaded

    // Trial buttons must speak synchronously from the tap (ReaderTts
    // contract) — never deferred through a coroutine. The trial routes
    // neural-first when a model is downloaded (builtin engine), and
    // falls back to the system voice otherwise.
    fun tryVoice(language: DetectedLanguage) {
        val ok = readerTts.speakTrial(language)
        if (!ok) {
            AppState.showToast(
                readerTts.lastError.value
                    ?: if (lang == "en") "Voice trial failed — see diagnostics below"
                    else "试听失败 · 见下方诊断",
            )
        }
    }

    Column {
        Text(
            text = I18n.t("pn.voice.h", lang),
            fontSize = 14.sp, fontWeight = FontWeight.W800, color = InkText,
        )
        Spacer(Modifier.height(8.dp))
        SegmentedControl(
            options = listOf(I18n.t("pn.engine.builtin", lang), I18n.t("pn.engine.system", lang)),
            selectedIndex = if (engine == "builtin") 0 else 1,
            onSelect = {
                uiSounds.playClick()
                AppState.setEngine(if (it == 0) "builtin" else "system")
            },
        )
        Spacer(Modifier.height(8.dp))
        if (engine == "builtin") {
            VoiceDownloadRow(
                title = I18n.t("pn.zh.b", lang), sub = I18n.t("pn.zh.s", lang),
                lang = lang, state = piperState,
                onTry = { tryVoice(DetectedLanguage.CHINESE) },
                onDownload = { downloader.startDownload(EngineDownloader.EngineId.PIPER_ZH) },
                onRetry = { downloader.retryDownload(EngineDownloader.EngineId.PIPER_ZH) },
                onCancel = { downloader.cancelDownload(EngineDownloader.EngineId.PIPER_ZH) },
                onDelete = { downloader.deleteDownload(EngineDownloader.EngineId.PIPER_ZH) },
            )
            Spacer(Modifier.height(8.dp))
            VoiceDownloadRow(
                title = I18n.t("pn.en.b", lang), sub = I18n.t("pn.en.s", lang),
                lang = lang, state = kokoroState,
                onTry = { tryVoice(DetectedLanguage.ENGLISH) },
                onDownload = { downloader.startDownload(EngineDownloader.EngineId.KOKORO_EN) },
                onRetry = { downloader.retryDownload(EngineDownloader.EngineId.KOKORO_EN) },
                onCancel = { downloader.cancelDownload(EngineDownloader.EngineId.KOKORO_EN) },
                onDelete = { downloader.deleteDownload(EngineDownloader.EngineId.KOKORO_EN) },
            )
            Spacer(Modifier.height(8.dp))
            Text(text = I18n.t("pn.kokoro.sel", lang), fontSize = 12.sp, fontWeight = FontWeight.W700, color = Ink2)
            Spacer(Modifier.height(6.dp))
            SegmentedControl(
                options = listOf("Heart", "Bella", "Michael", "Emma"),
                selectedIndex = listOf("af_heart", "af_bella", "am_michael", "bf_emma").indexOf(kokoro).coerceAtLeast(0),
                onSelect = {
                    uiSounds.playClick()
                    AppState.setKokoroVoice(listOf("af_heart", "af_bella", "am_michael", "bf_emma")[it])
                },
            )
            Spacer(Modifier.height(8.dp))
            // Live neural state (never a static claim): neural speech is
            // the primary path once a model is downloaded and the
            // espeak-ng phonemizer is up; otherwise the reason is shown.
            val piperDownloaded = piperState is EngineDownloader.DownloadState.Downloaded
            val kokoroDownloaded = kokoroState is EngineDownloader.DownloadState.Downloaded
            val piperNeuralReady = piperDownloaded && readerTts.neuralReady(DetectedLanguage.CHINESE)
            val kokoroNeuralReady = kokoroDownloaded && readerTts.neuralReady(DetectedLanguage.ENGLISH)
            val neuralReasonLanguage =
                if (piperDownloaded) DetectedLanguage.CHINESE else DetectedLanguage.ENGLISH
            StatusLine(
                when {
                    piperNeuralReady || kokoroNeuralReady -> if (lang == "en") {
                        "On-device neural voice ready · trials and narration use Kokoro/Piper synthesis"
                    } else {
                        "本机神经语音已就绪 · 试听与朗读使用本机 Kokoro/Piper 合成"
                    }
                    piperDownloaded || kokoroDownloaded -> if (lang == "en") {
                        "Model downloaded & verified · " +
                            (readerTts.neuralUnavailableReason(neuralReasonLanguage)
                                ?: "neural voice unavailable for now")
                    } else {
                        "模型已下载并校验（本机）· " +
                            (readerTts.neuralUnavailableReason(neuralReasonLanguage)
                                ?: "神经语音暂不可用")
                    }
                    else -> if (lang == "en") {
                        "Models download from HuggingFace (automatic mirror fallback if unreachable) and are verified (SHA-256) on-device"
                    } else {
                        "模型从 HuggingFace 下载（无法连接时自动尝试备用镜像）· 下载后在本机校验（SHA-256）"
                    }
                },
            )
        } else {
            SegmentedControl(
                options = listOf(
                    I18n.t("pn.lang.auto", lang),
                    if (lang == "en") "Chinese" else "中文",
                    if (lang == "en") "English" else "英文",
                ),
                selectedIndex = when (langMode) {
                    TtsLangMode.ZH -> 1
                    TtsLangMode.EN -> 2
                    TtsLangMode.AUTO -> 0
                },
                onSelect = {
                    uiSounds.playClick()
                    readerTts.setLangMode(
                        when (it) {
                            1 -> TtsLangMode.ZH
                            2 -> TtsLangMode.EN
                            else -> TtsLangMode.AUTO
                        },
                    )
                },
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = {
                uiSounds.playClick()
                // Synchronous from the tap (ReaderTts contract).
                val ok = readerTts.speakTrialCurrent()
                if (!ok) {
                    AppState.showToast(
                        readerTts.lastError.value
                            ?: if (lang == "en") "Voice trial failed — see diagnostics below"
                            else "试听失败 · 见下方诊断",
                    )
                }
            }) {
                Text(I18n.t("pn.try.sys", lang), fontSize = 12.sp)
            }
        }
        // System-TTS fix path (acceptance v1.2 §1b): shown in BOTH engine
        // branches. Init failure (OPPO code -1: no engine installed or
        // disabled) and missing voice data both need an action, not just
        // a diagnostics line. The "install engine" button tries the Play
        // Store page first, then the web page, then falls back to a toast
        // (OPPO China ROMs have no Play Store — system TTS settings is
        // the path that always works there).
        val ttsInitFailed = ttsStatus is ReaderTts.EngineStatus.Error
        if (ttsInitFailed || missingLang != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = when {
                    ttsInitFailed -> if (lang == "en") {
                        "System voice failed to initialise — no TTS engine on this device (common on OPPO/ColorOS China ROMs: no engine pre-installed)"
                    } else {
                        "系统语音初始化失败 · 本机没有可用的语音引擎，或引擎被禁用（OPPO/ColorOS 国行机常见：未预装语音引擎）"
                    }
                    missingLang == DetectedLanguage.CHINESE -> if (lang == "en") {
                        "No Chinese voice data installed for the system voice"
                    } else {
                        "没有中文语音数据：系统语音引擎未安装中文发音"
                    }
                    else -> if (lang == "en") {
                        "No English voice data installed for the system voice"
                    } else {
                        "没有英文语音数据：系统语音引擎未安装英文发音"
                    }
                },
                fontSize = 11.sp, color = OrangeAccent,
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (ttsInitFailed) {
                    Button(
                        onClick = {
                            uiSounds.playClick()
                            openTtsEngineInstall(context, readerTts, lang)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = OrangeAccent),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            if (lang == "en") "Install voice engine" else "安装语音引擎",
                            fontSize = 12.sp, color = Color.White,
                        )
                    }
                } else {
                    Button(
                        onClick = {
                            uiSounds.playClick()
                            val intent = readerTts.voiceDataInstallIntent()
                            if (intent.resolveActivity(context.packageManager) != null) {
                                context.startActivity(intent)
                            } else {
                                AppState.showToast(
                                    if (lang == "en") "No voice-data installer on this device — open system TTS settings instead"
                                    else "本机没有语音数据安装器 · 请改用系统语音设置",
                                )
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = OrangeAccent),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            if (lang == "en") "Install voice data" else "安装语音数据",
                            fontSize = 12.sp, color = Color.White,
                        )
                    }
                }
                OutlinedButton(
                    onClick = {
                        uiSounds.playClick()
                        val intent = readerTts.ttsSettingsIntent()
                        runCatching { context.startActivity(intent) }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        if (lang == "en") "TTS settings" else "系统语音设置",
                        fontSize = 12.sp,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        StatusLine(readerTts.engineStatusLine())
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .border(1.dp, LineColor, RoundedCornerShape(10.dp))
                .padding(vertical = 7.dp, horizontal = 10.dp),
        ) {
            Text(text = lastError ?: diag, fontSize = 11.sp, color = Ink2)
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(I18n.t("pn.check.b", lang), fontSize = 13.sp, fontWeight = FontWeight.W700, color = InkText)
                Text(I18n.t("pn.check.s", lang), fontSize = 11.sp, color = Ink2)
            }
            Button(
                onClick = {
                    uiSounds.playClick()
                    scope.launch {
                        Chime.play()
                        AppState.toast("toast.chime")
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = InkText),
            ) {
                Text(I18n.t("pn.check.btn", lang), fontSize = 12.sp, color = Color.White)
            }
        }
        PanelHint(
            if (lang == "en") {
                "Voices come from official open-source repos: Kokoro-82M (Apache 2.0) · " +
                    "Piper zh_CN-huayan (MIT). Models download from HuggingFace (with a " +
                    "mirror fallback) and are verified (SHA-256) on-device; once downloaded, " +
                    "trials and narration prefer on-device neural synthesis and fall back to " +
                    "the system voice only when neural is unavailable. Speed follows the flow speed above."
            } else {
                "语音来自官方开源仓库：Kokoro-82M（Apache 2.0）· Piper zh_CN-huayan（MIT）。" +
                    "模型从 HuggingFace 下载（无法连接时自动尝试备用镜像）并在本机校验（SHA-256）；" +
                    "下载完成后试听与朗读优先使用本机神经语音，仅在神经语音不可用时回退系统语音。语速跟随上方流动速度。"
            },
        )
    }
}

/** Open the TTS-engine installer: Play Store page → web page → toast (no store on OPPO China ROMs). */
private fun openTtsEngineInstall(context: Context, readerTts: ReaderTts, lang: String) {
    val market = readerTts.ttsEngineInstallIntent()
    if (market.resolveActivity(context.packageManager) != null) {
        context.startActivity(market)
        return
    }
    val web = readerTts.ttsEngineInstallWebIntent()
    if (web.resolveActivity(context.packageManager) != null) {
        context.startActivity(web)
        return
    }
    AppState.showToast(
        if (lang == "en") "No app store on this device — install/enable a TTS engine in system TTS settings"
        else "本机没有应用商店 · 请在系统语音设置中安装或启用语音引擎",
    )
}

/** One built-in engine row: title/sub + try/download + live progress / retry / delete. */
@Composable
private fun VoiceDownloadRow(
    title: String,
    sub: String,
    lang: String,
    state: EngineDownloader.DownloadState,
    onTry: () -> Unit,
    onDownload: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val uiSounds = rememberUiSounds()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Surface2)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 13.sp, fontWeight = FontWeight.W700, color = InkText)
                Text(sub, fontSize = 11.sp, color = Ink2)
            }
            OutlinedButton(onClick = { uiSounds.playClick(); onTry() }) { Text(I18n.t("btn.try", lang), fontSize = 12.sp) }
            Spacer(Modifier.width(6.dp))
            when (state) {
                is EngineDownloader.DownloadState.NotDownloaded -> {
                    Button(
                        onClick = { uiSounds.playClick(); onDownload() },
                        colors = ButtonDefaults.buttonColors(containerColor = InkText),
                    ) { Text(I18n.t("btn.download", lang), fontSize = 12.sp, color = Color.White) }
                }
                is EngineDownloader.DownloadState.Connecting -> {
                    OutlinedButton(onClick = { uiSounds.playClick(); onCancel() }) {
                        Text(if (lang == "en") "Cancel" else "取消", fontSize = 12.sp)
                    }
                }
                is EngineDownloader.DownloadState.Downloading -> {
                    OutlinedButton(onClick = { uiSounds.playClick(); onCancel() }) {
                        Text(if (lang == "en") "Cancel" else "取消", fontSize = 12.sp)
                    }
                }
                is EngineDownloader.DownloadState.Verifying -> {
                    Text(I18n.t("btn.downloading", lang), fontSize = 12.sp, color = Ink2)
                }
                is EngineDownloader.DownloadState.Downloaded -> {
                    Text(I18n.t("btn.downloaded", lang), fontSize = 12.sp, fontWeight = FontWeight.W700, color = OrangeAccent)
                    Spacer(Modifier.width(6.dp))
                    TextButton(onClick = { uiSounds.playClick(); onDelete() }) {
                        Text(if (lang == "en") "Delete" else "删除", fontSize = 12.sp, color = Ink2)
                    }
                }
                is EngineDownloader.DownloadState.Failed -> {
                    Button(
                        onClick = { uiSounds.playClick(); onRetry() },
                        colors = ButtonDefaults.buttonColors(containerColor = OrangeAccent),
                    ) {
                        Text(if (lang == "en") "Retry" else "重试", fontSize = 12.sp, color = Color.White)
                    }
                }
            }
        }
        when (state) {
            is EngineDownloader.DownloadState.Connecting -> {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = OrangeAccent,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = (if (lang == "en") "Connecting to " else "正在连接") +
                        " ${state.sourceLabel}… · ${state.fileLabel}",
                    fontSize = 11.sp, color = Ink2,
                )
            }
            is EngineDownloader.DownloadState.Downloading -> {
                Spacer(Modifier.height(8.dp))
                val fraction = if (state.bytesTotal > 0) {
                    (state.bytesDownloaded.toFloat() / state.bytesTotal).coerceIn(0f, 1f)
                } else 0f
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth(),
                    color = OrangeAccent,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${(fraction * 100).toInt()}% · " +
                        "${formatVoiceBytes(state.bytesDownloaded)} / ${formatVoiceBytes(state.bytesTotal)}" +
                        " · ${state.fileLabel}",
                    fontSize = 11.sp, color = Ink2,
                )
            }
            is EngineDownloader.DownloadState.Verifying -> {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (lang == "en") "Verifying download (size + SHA-256)…" else "正在校验下载（大小 + SHA-256）…",
                    fontSize = 11.sp, color = Ink2,
                )
            }
            is EngineDownloader.DownloadState.Failed -> {
                Spacer(Modifier.height(8.dp))
                Text(text = state.message, fontSize = 11.sp, color = OrangeAccent)
            }
            else -> Unit
        }
    }
}

private fun formatVoiceBytes(bytes: Long): String {
    val mb = bytes / 1024f / 1024f
    return if (mb >= 10) "${mb.toInt()} MB" else String.format(Locale.US, "%.1f MB", mb)
}

// ---------------------------------------------------------------------------
// Font panel: i18n toggle + font + size + night (§1.3).
// Acceptance #9: five device system faces (SYSTEM / SANS / SERIF / MONO /
// HAND — see FontChoice's doc; nothing downloaded, nothing bundled). Each
// option is a row rendered in its own typeface, so the difference is
// visible before tapping; selecting applies immediately to the reading
// text and persists via DataStore (AppState.setFontChoice), so it survives
// a restart. Font only changes the typeface — narration and focus sync
// are untouched. The old ROUNDED entry is gone: no rounded CJK face
// exists on the device, so it used to render as plain sans (a fake
// option); MONO (Noto Sans Mono CJK) is the genuinely distinct face.
// ---------------------------------------------------------------------------

@Composable
fun FontPanel(lang: String) {
    val fontChoice by AppState.fontChoice.collectAsStateWithLifecycle()
    val fontSize by AppState.fontSizeSp.collectAsStateWithLifecycle()
    val nightManual by AppState.nightManual.collectAsStateWithLifecycle()
    val nightAuto by AppState.nightAuto.collectAsStateWithLifecycle()
    val night by AppState.night.collectAsStateWithLifecycle()
    val uiSounds = rememberUiSounds()
    Column {
        PanelHeading(I18n.t("pn.lang.h", lang))
        SegmentedControl(
            options = listOf("中文", "English"),
            selectedIndex = if (lang == "zh") 0 else 1,
            onSelect = {
                uiSounds.playClick()
                val to = if (it == 0) "zh" else "en"
                AppState.setLanguage(to)
                // A8 fix: toast names the language just selected.
                AppState.showToast(
                    I18n.t("toast.lang", to, I18n.t(if (to == "zh") "toast.lang.zh" else "toast.lang.en", to)),
                )
            },
        )
        PanelHeading(I18n.t("pn.font.h", lang))
        FontChoice.entries.forEach { choice ->
            FontOptionRow(
                choice = choice,
                lang = lang,
                selected = fontChoice == choice,
                onSelect = {
                    AppState.setFontChoice(choice)
                    AppState.toast("toast.font", lang, I18n.t("font.${choice.key}", lang))
                },
            )
            Spacer(Modifier.height(6.dp))
        }
        PanelHint(I18n.t("pn.font.hint", lang))
        Spacer(Modifier.height(8.dp))
        LivelySlider(
            value = fontSize.toFloat(),
            onValueChange = { AppState.setFontSizeSp(it.toInt()) },
            valueRange = 16f..24f,
            steps = 7,
            bubbleText = "${fontSize}px",
        )
        PanelHeading(I18n.t("pn.night.h", lang))
        SegmentedControl(
            options = listOf(I18n.t("pn.night.day", lang), I18n.t("pn.night.on", lang)),
            selectedIndex = if (night) 1 else 0,
            onSelect = {
                uiSounds.playClick()
                val on = it == 1
                AppState.setNightManual(on)
                AppState.toast(if (on) "toast.night.on" else "toast.night.off")
            },
        )
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = {
                uiSounds.playClick()
                val on = !nightAuto
                AppState.setNightAuto(on)
                AppState.toast(if (on) "toast.night.auto.on" else "toast.night.auto.off")
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                I18n.t(
                    "night.auto", lang,
                    I18n.t(if (nightAuto) "night.auto.on" else "night.auto.off", lang),
                ),
                fontSize = 12.sp,
            )
        }
        PanelHint(I18n.t("pn.night.hint", lang))
    }
}

/**
 * One font option: name + a live preview line rendered in that face, with
 * a check mark when selected. The preview is the point — SYSTEM and SANS
 * render identically on most devices, and the user can see that here
 * instead of wondering why "nothing changed" after tapping.
 */
@Composable
private fun FontOptionRow(
    choice: FontChoice,
    lang: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val family = choice.toFontFamily()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) SoftBackground else Surface2)
            .border(1.dp, if (selected) OrangeAccent else LineColor, RoundedCornerShape(14.dp))
            .uiClick { onSelect() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = I18n.t("font.${choice.key}", lang),
                fontSize = 14.sp, fontWeight = FontWeight.W800, color = InkText,
                fontFamily = family,
            )
            Text(
                text = "山有木兮木有枝 · FlowReader 123",
                fontSize = 13.sp, color = Ink2,
                fontFamily = family,
            )
        }
        if (selected) {
            Icon(
                Icons.Filled.Check,
                contentDescription = null,
                tint = OrangeAccent,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Sleep panel (§4.5)
// ---------------------------------------------------------------------------

@Composable
fun SleepPanel(lang: String, vm: ReaderViewModel) {
    val mode by AppState.sleepMode.collectAsStateWithLifecycle()
    val remaining by AppState.sleepRemainingMin.collectAsStateWithLifecycle()
    val options = listOf(
        SleepMode.MIN_15 to I18n.t("sl.15", lang),
        SleepMode.MIN_30 to I18n.t("sl.30", lang),
        SleepMode.MIN_45 to I18n.t("sl.45", lang),
        SleepMode.MIN_60 to I18n.t("sl.60", lang),
        SleepMode.CHAPTER_END to I18n.t("sl.chapter", lang),
        SleepMode.OFF to I18n.t("sl.off", lang),
    )
    Column {
        Text(
            text = I18n.t("pn.sleep.h", lang),
            fontSize = 14.sp, fontWeight = FontWeight.W800, color = InkText,
        )
        Spacer(Modifier.height(8.dp))
        // 3-column × 2-row grid
        for (row in 0..1) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (col in 0..2) {
                    val (m, label) = options[row * 3 + col]
                    val selected = mode == m
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) InkText else Surface2)
                            .border(1.dp, if (selected) InkText else LineColor, RoundedCornerShape(10.dp))
                            .uiClick { vm.setSleepMode(m) }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label, fontSize = 12.sp, fontWeight = FontWeight.W700,
                            color = if (selected) Color.White else InkText,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
        StatusLine(
            when (mode) {
                SleepMode.OFF -> I18n.t("pn.sleep.off", lang)
                SleepMode.CHAPTER_END -> I18n.t("pn.sleep.on.chapter", lang)
                else -> I18n.t("pn.sleep.on", lang, mode.minutes() ?: 0, remaining)
            },
        )
        PanelHint(I18n.t("pn.sleep.hint", lang))
    }
}

// ---------------------------------------------------------------------------
// Nodes panel: review nodes + bookmarks + history (§3.4)
// ---------------------------------------------------------------------------

@Composable
fun NodesPanel(lang: String, vm: ReaderViewModel) {
    val chapter = vm.chapter()
    val nodesMap by AppState.nodes.collectAsStateWithLifecycle()
    val bookmarks by AppState.bookmarks.collectAsStateWithLifecycle()
    val history by AppState.history.collectAsStateWithLifecycle()
    val note by AppState.bookmarkNote.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val nodes = chapter?.let { nodesMap[it.id].orEmpty() }.orEmpty()

    // Item 5: nodes JSON export/import via the Storage Access Framework.
    // Export writes the Room nodes for the current book; import applies a
    // JSON document back to Room (matched by id or original name) and then
    // refreshes the in-memory node map so renames/deletes show at once.
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uiSounds = rememberUiSounds()
    val bookId = chapter?.bookId
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null || bookId == null) return@rememberLauncherForActivityResult
        scope.launch {
            val repo = (context.applicationContext as FlowReaderApp).container.bookRepository
            val json = repo.exportNodesJson(bookId)
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                }
            }.onSuccess {
                AppState.toast("toast.node.exported")
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null || bookId == null) return@rememberLauncherForActivityResult
        scope.launch {
            val repo = (context.applicationContext as FlowReaderApp).container.bookRepository
            val json = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader().use { it?.readText() }
            }.getOrNull() ?: return@launch
            val matched = repo.importNodesJson(bookId, json)
            when {
                matched < 0 -> AppState.toast("toast.node.invalid")
                matched == 0 -> AppState.toast("toast.node.none")
                else -> {
                    AppState.refreshActiveBook()
                    AppState.toast("toast.node.imported", AppState.language.value, matched)
                }
            }
        }
    }
    Column {
        Text(
            text = I18n.t("pn.nodes.h", lang),
            fontSize = 14.sp, fontWeight = FontWeight.W800, color = InkText,
        )
        Spacer(Modifier.height(8.dp))
        if (nodes.isEmpty()) {
            Text(text = "—", fontSize = 12.sp, color = Ink3)
        }
        nodes.forEach { node ->
            NodeRow(lang, node, chapter?.id ?: "") { newName ->
                if (chapter != null) {
                    AppState.renameNode(chapter.id, node.id, newName)
                    AppState.toast("toast.node.renamed")
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    uiSounds.playClick()
                    exportLauncher.launch("flowreader-nodes.json")
                },
                modifier = Modifier.weight(1f),
            ) { Text(I18n.t("pn.nodes.exp", lang), fontSize = 12.sp) }
            OutlinedButton(
                onClick = {
                    uiSounds.playClick()
                    importLauncher.launch(arrayOf("application/json"))
                },
                modifier = Modifier.weight(1f),
            ) { Text(I18n.t("pn.nodes.imp", lang), fontSize = 12.sp) }
        }
        PanelHint(I18n.t("pn.nodes.hint", lang))
        PanelHeading(I18n.t("pn.bm.h", lang))
        BasicTextField(
            value = note,
            onValueChange = { AppState.setBookmarkNote(it) },
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Surface2)
                .padding(10.dp),
            singleLine = true,
            decorationBox = { inner ->
                if (note.isEmpty()) Text(I18n.t("pn.bm.ph", lang), fontSize = 12.sp, color = Ink3)
                inner()
            },
        )
        Spacer(Modifier.height(6.dp))
        Button(
            onClick = {
                uiSounds.playClick()
                val ch = vm.chapter() ?: return@Button
                val para = ch.paragraphs.getOrNull(state.paraIndex) ?: return@Button
                AppState.addBookmark(ch.bookId, ch.index, state.paraIndex, para.text, note)
                AppState.toast(
                    "toast.bm.added", lang,
                    if (lang == "en") ch.shortEn else ch.shortZh, state.paraIndex + 1,
                )
            },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = OrangeAccent),
        ) {
            Text(I18n.t("pn.bm.add", lang), fontSize = 13.sp, color = Color.White)
        }
        Spacer(Modifier.height(6.dp))
        if (bookmarks.isEmpty()) {
            Text(I18n.t("pn.bm.empty", lang), fontSize = 11.sp, color = Ink3, lineHeight = 17.sp)
        }
        bookmarks.forEach { bm ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = bm.snippet,
                        fontSize = 12.sp, color = InkText,
                    )
                    if (bm.note.isNotEmpty()) {
                        Text(text = bm.note, fontSize = 11.sp, color = Ink2)
                    }
                }
                OutlinedButton(onClick = {
                    uiSounds.playClick()
                    vm.loadChapterByNumber(
                        AppState.book.value?.chapters?.getOrNull(bm.chapterIndex)?.number ?: 2,
                        para = bm.paraIndex, silent = true,
                    )
                    AppState.toast("toast.bm.jump")
                }) { Text(I18n.t("pn.bm.jump", lang), fontSize = 11.sp) }
                Spacer(Modifier.width(4.dp))
                OutlinedButton(onClick = {
                    uiSounds.playClick()
                    AppState.deleteBookmark(bm.id)
                    AppState.toast("toast.bm.deleted")
                }) { Text(I18n.t("pn.nodes.delete", lang), fontSize = 11.sp) }
            }
        }
        PanelHeading(I18n.t("pn.hist.h", lang))
        if (history.isEmpty()) {
            Text(I18n.t("pn.hist.empty", lang), fontSize = 11.sp, color = Ink3, lineHeight = 17.sp)
        }
        val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
        history.forEach { h ->
            val ch = AppState.book.value?.chapters?.getOrNull(h.chapterIndex)
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (lang == "en") (ch?.titleEn ?: "") else (ch?.titleZh ?: ""),
                        fontSize = 12.sp, color = InkText, fontWeight = FontWeight.W600,
                    )
                    Text(
                        text = I18n.t("para.counter", lang, h.paraIndex + 1, ch?.paraCount ?: 0) +
                            " · " + fmt.format(Date(h.time)),
                        fontSize = 11.sp, color = Ink2,
                    )
                }
                OutlinedButton(onClick = {
                    uiSounds.playClick()
                    vm.loadChapterByNumber(ch?.number ?: 2, para = h.paraIndex, silent = true)
                    AppState.toast("toast.resume")
                }) { Text(I18n.t("pn.hist.resume", lang), fontSize = 11.sp) }
            }
        }
    }
}

@Composable
private fun NodeRow(lang: String, node: com.flowreader.app.data.model.ReviewNode, chapterId: String, onRename: (String) -> Unit) {
    var text by remember(node.id, node.name) { mutableStateOf(node.name) }
    val uiSounds = rememberUiSounds()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(10.dp))
                .background(if (node.deleted) Surface3 else Surface2)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(
                fontSize = 12.sp,
                color = if (node.deleted) Ink3 else InkText,
            ),
        )
        Spacer(Modifier.width(6.dp))
        if (node.deleted) {
            Text(
                text = I18n.t("pn.nodes.deleted", lang),
                fontSize = 11.sp, color = Ink3,
            )
            Spacer(Modifier.width(6.dp))
            OutlinedButton(onClick = {
                uiSounds.playClick()
                AppState.restoreNode(chapterId, node.id)
                AppState.toast("toast.node.restored")
            }) { Text(I18n.t("pn.nodes.restore", lang), fontSize = 11.sp) }
        } else {
            OutlinedButton(onClick = {
                uiSounds.playClick()
                onRename(text)
            }) { Text(if (lang == "en") "Save" else "保存", fontSize = 11.sp) }
            Spacer(Modifier.width(4.dp))
            OutlinedButton(onClick = {
                uiSounds.playClick()
                AppState.deleteNode(chapterId, node.id)
                AppState.toast("toast.node.deleted")
            }) { Text(I18n.t("pn.nodes.delete", lang), fontSize = 11.sp) }
        }
    }
}
