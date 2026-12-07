package com.flowreader.app.navigation

import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.flowreader.app.FlowReaderApp
import com.flowreader.app.service.PlaybackService
import com.flowreader.app.tts.ReaderTts
import com.flowreader.app.ui.AppState
import com.flowreader.app.ui.home.BookshelfScreen
import com.flowreader.app.ui.home.HomeScreen
import com.flowreader.app.ui.reader.OpenPanel
import com.flowreader.app.ui.reader.ReaderScreen
import com.flowreader.app.ui.reader.ReaderViewModel
import com.flowreader.app.ui.theme.FlowReaderTheme
import kotlinx.coroutines.delay

/** Navigation destinations. Keep route names stable — deep links may use them later. */
object Destinations {
    const val HOME = "home"
    const val BOOKSHELF = "bookshelf"
    const val READER = "reader?chapter={chapter}&para={para}&panel={panel}&minimal={minimal}&play={play}"
    fun reader(chapter: Int = 2, para: Int = 0, panel: OpenPanel = OpenPanel.NONE, minimal: Boolean = false, play: Boolean = false): String =
        "reader?chapter=$chapter&para=$para&panel=${panel.name}&minimal=$minimal&play=$play"
}

/**
 * App navigation graph. Home (start) + Reader.
 * The night theme is applied here from AppState.night (manual toggle wins,
 * else the 22:00–07:00 auto window, re-evaluated every 60 s).
 * Toasts are hosted here once, from AppState.toast.
 */
@Composable
fun AppNavHost() {
    val context = LocalContext.current
    val navController = rememberNavController()
    val night by AppState.night.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        AppState.init(context.applicationContext)
        // Persistence handoff (item 7): the active book comes from Room —
        // bind once so imports replace the sample book everywhere.
        val container = (context.applicationContext as FlowReaderApp).container
        AppState.bindActiveBook(container.bookRepository)
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            AppState.reevaluateNight()
        }
    }
    LaunchedEffect(Unit) {
        AppState.toast.collect { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    FlowReaderTheme(darkTheme = night) {
        // PlaybackHost stays composed for the whole app lifetime (it owns no
        // UI) so audio keeps running after leaving the Reader — see below.
        PlaybackHost()
        NavHost(navController = navController, startDestination = Destinations.HOME) {
            composable(Destinations.HOME) {
                HomeScreen(
                    onOpenReader = { chapter, para, panel, minimal, play ->
                        navController.navigate(Destinations.reader(chapter, para, panel, minimal, play))
                    },
                    onOpenBookshelf = { navController.navigate(Destinations.BOOKSHELF) },
                )
            }
            // Bookshelf ("我的" tab, v1.2 #4): all books, tap to open,
            // delete imported books. Home stays below it on the back stack.
            composable(Destinations.BOOKSHELF) {
                BookshelfScreen(
                    onOpenReader = { chapter, para, panel, minimal, play ->
                        navController.navigate(Destinations.reader(chapter, para, panel, minimal, play))
                    },
                    onNavigateHome = {
                        navController.popBackStack(Destinations.HOME, inclusive = false)
                    },
                )
            }
            composable(
                route = Destinations.READER,
                arguments = listOf(
                    navArgument("chapter") { type = NavType.IntType; defaultValue = 2 },
                    navArgument("para") { type = NavType.IntType; defaultValue = 0 },
                    navArgument("panel") { type = NavType.StringType; defaultValue = OpenPanel.NONE.name },
                    navArgument("minimal") { type = NavType.BoolType; defaultValue = false },
                    navArgument("play") { type = NavType.BoolType; defaultValue = false },
                ),
            ) { backStackEntry ->
                val chapter = backStackEntry.arguments?.getInt("chapter") ?: 2
                val para = backStackEntry.arguments?.getInt("para") ?: 0
                val panel = runCatching {
                    OpenPanel.valueOf(backStackEntry.arguments?.getString("panel") ?: OpenPanel.NONE.name)
                }.getOrDefault(OpenPanel.NONE)
                val minimal = backStackEntry.arguments?.getBoolean("minimal") ?: false
                val play = backStackEntry.arguments?.getBoolean("play") ?: false
                ReaderScreen(
                    onBack = { navController.popBackStack() },
                    initialChapter = chapter,
                    initialPara = para,
                    openPanel = panel,
                    minimal = minimal,
                    play = play,
                )
            }
        }
    }
}

/**
 * App-level playback host — no UI, never leaves the composition.
 *
 * Owns the TTS / ambience / MediaSession lifecycle that used to live in
 * ReaderScreen (items 2, 3, 6), so it keeps working after the user leaves
 * the Reader: the ReaderViewModel is activity-scoped and shared with the
 * Reader, the focus stepper and sleep ticker run in its scope, and this
 * host keeps collecting its requests here. Leaving the Reader does not
 * pause anything (ReaderViewModel.backToHome only cancels the auto-advance
 * countdown); playback stops from the dock or the lock-screen controls,
 * and the service stops when nothing is active.
 */
@Composable
private fun PlaybackHost() {
    val context = LocalContext.current
    val activity = context as ComponentActivity
    val viewModel: ReaderViewModel = viewModel(viewModelStoreOwner = activity)
    val container = (context.applicationContext as FlowReaderApp).container
    val readerTts = container.readerTts
    val ambiencePlayer = container.ambiencePlayer
    val state by viewModel.state.collectAsStateWithLifecycle()
    val ttsOn by AppState.ttsOn.collectAsStateWithLifecycle()
    val ambienceActive by AppState.ambienceActive.collectAsStateWithLifecycle()

    // Item 2: forward TTS word/char boundaries to the focus marker.
    // onParagraphDone is deliberately NOT wired to advance — the ViewModel
    // timer stepper already advances; wiring it here would skip a paragraph.
    DisposableEffect(readerTts) {
        readerTts.listener = object : ReaderTts.Listener {
            override fun onFocusChar(charIndex: Int) {
                viewModel.syncFocusToChar(charIndex)
            }
            override fun onParagraphStarted() {}
            override fun onParagraphDone() {}
            override fun onError(message: String) {}
        }
        onDispose { readerTts.listener = null }
    }
    // Item 2: speak each paragraph the ViewModel requests. If the engine is
    // not ready, speakParagraph returns false and the timer stepper (already
    // running) is the fallback — never silent.
    LaunchedEffect(Unit) {
        viewModel.speakRequest.collect { text ->
            readerTts.speakParagraph(text, speed = AppState.speed.value)
        }
    }
    // Item 2: pause TTS when playback pauses or TTS is switched off.
    LaunchedEffect(state.playing, ttsOn) {
        if (!state.playing || !ttsOn) readerTts.pause()
    }

    // Item 3: drive the real AmbiencePlayer from the selection state.
    // The diff is against the player's own active set, so re-subscribing
    // (e.g. after rotation) is safe and never double-starts a track.
    LaunchedEffect(Unit) {
        AppState.ambienceActive.collect { desired ->
            val actual = ambiencePlayer.activeIds.value
            for (id in desired - actual) ambiencePlayer.toggle(id)
            for (id in actual - desired) ambiencePlayer.toggle(id)
        }
    }
    LaunchedEffect(Unit) {
        AppState.ambienceVolume.collect { v -> ambiencePlayer.setMasterVolume(v) }
    }
    // Item 3: sleep-timer finish fades the ambience out over 1.5 s through
    // the player (fadeOutAllAndStop is fire-and-forget).
    LaunchedEffect(state.sleepFired) {
        if (state.sleepFired) {
            viewModel.consumeSleepFired()
            ambiencePlayer.fadeOutAllAndStop()
        }
    }

    // Item 6: MediaSession lifecycle. The ViewModel is registered as the
    // lock-screen / headphone-remote listener BEFORE the service starts,
    // and the service runs only while playback or ambience is active
    // (TTS only speaks while playing, so it is covered by `playing`).
    val serviceActive = state.playing || ambienceActive.isNotEmpty()
    LaunchedEffect(serviceActive) {
        if (serviceActive) {
            container.playbackControlListener = viewModel
            PlaybackService.start(context)
        } else {
            PlaybackService.stop(context)
        }
    }
}
