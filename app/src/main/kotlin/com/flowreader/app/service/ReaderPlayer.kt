package com.flowreader.app.service

import android.content.Context
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * The MediaSession's player (ARCHITECTURE.md §4.4).
 *
 * FlowReader's "playback" is TTS narration, not an audio file, so this is a
 * [SimpleBasePlayer] that models playback state instead of decoding media:
 * - playlist = one item per paragraph of the current chapter (so the
 *   lock-screen next/previous buttons map to paragraphs, not chapters);
 *   each item carries the chapter metadata (title = current chapter title,
 *   artist = book title, album = "FlowReader")
 * - `playWhenReady` mirrors the Reader engine's `playing` state
 * - play / pause arrive as [handleSetPlayWhenReady]; next / previous arrive
 *   as [handleSeek] with the target paragraph index. Both are forwarded to
 *   the [PlaybackControlListener] (the ReaderViewModel). There is no
 *   `onPlay`/`onSkipToNext` in `MediaSession.Callback` in media3 1.4.1 —
 *   transport commands go straight to the player, so no session-callback
 *   override is needed (or possible) for them.
 *
 * The Reader engine drives this player through [setNowPlaying] and
 * [setPlaying]; the MediaSession drives the engine back through the
 * listener. Listener calls must be idempotent — the same user tap may be
 * delivered through more than one path, so a duplicate call must be a
 * no-op when the state already matches.
 *
 * Position/duration are unknown (TTS has no fixed track length): items are
 * not seekable within themselves and position reports 0, so the lock-screen
 * UI shows metadata + transport controls without a seek bar.
 */
class ReaderPlayer(context: Context) : SimpleBasePlayer(context.applicationContext.mainLooper) {

    var controlListener: PlaybackControlListener? = null

    @Volatile
    private var playing: Boolean = false

    @Volatile
    private var bookTitle: String = "FlowReader"

    @Volatile
    private var chapterTitle: String = "FlowReader"

    @Volatile
    private var paraIndex: Int = 0

    @Volatile
    private var totalParas: Int = 1

    /** Last play/pause state forwarded to the listener (idempotency guard). */
    @Volatile
    private var lastDispatchedPlaying: Boolean? = null

    /**
     * Set once [handleRelease] runs. After release, SimpleBasePlayer
     * rejects state updates — every public mutator and handler checks
     * this first so a late call from the engine or the session can never
     * throw (acceptance fix #7b: player lifecycle).
     */
    @Volatile
    private var released: Boolean = false

    private fun mediaItemFor(index: Int): MediaItem = MediaItem.Builder()
        .setMediaId("flowreader-para-$index")
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(chapterTitle)
                .setArtist(bookTitle)
                .setAlbumTitle("FlowReader")
                .build(),
        )
        .build()

    private fun playlist(): List<MediaItemData> =
        (0 until totalParas.coerceAtLeast(1)).map { index ->
            MediaItemData.Builder("flowreader-para-$index")
                .setMediaItem(mediaItemFor(index))
                .setIsSeekable(false)
                .setIsDynamic(false)
                .setDurationUs(C.TIME_UNSET)
                .build()
        }

    override fun getState(): State {
        val commands = Player.Commands.Builder()
            .add(Player.COMMAND_PLAY_PAUSE)
            .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            .add(Player.COMMAND_GET_TIMELINE)
            .add(Player.COMMAND_GET_CURRENT_MEDIA_ITEM)
            .add(Player.COMMAND_GET_METADATA)
            .add(Player.COMMAND_STOP)
            .build()
        val count = totalParas.coerceAtLeast(1)
        return State.Builder()
            .setAvailableCommands(commands)
            .setPlayWhenReady(
                playing,
                Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST,
            )
            .setPlaybackState(Player.STATE_READY)
            .setPlaybackParameters(PlaybackParameters.DEFAULT)
            .setPlaylist(playlist())
            .setPlaylistMetadata(
                MediaMetadata.Builder()
                    .setTitle(chapterTitle)
                    .setArtist(bookTitle)
                    .setAlbumTitle("FlowReader")
                    .build(),
            )
            .setCurrentMediaItemIndex(paraIndex.coerceIn(0, count - 1))
            .setContentPositionMs(0L)
            .build()
    }

    /**
     * Update the lock-screen metadata and the paragraph playlist. Called on
     * chapter change, paragraph change and import. A no-op after release.
     *
     * The playlist is materialised in full on every [getState], so the
     * paragraph count is capped at [MAX_PLAYLIST_ITEMS]: a giant imported
     * chapter (thousands of paragraphs) would otherwise rebuild a huge
     * playlist on every paragraph change. The reader itself is unaffected
     * — only the lock-screen next/previous window is truncated, and the
     * current index is clamped into it.
     */
    fun setNowPlaying(bookTitle: String, chapterTitle: String, paraIndex: Int, totalParas: Int) {
        if (released) return
        this.bookTitle = bookTitle
        this.chapterTitle = chapterTitle
        this.totalParas = totalParas.coerceIn(1, MAX_PLAYLIST_ITEMS)
        this.paraIndex = paraIndex.coerceIn(0, this.totalParas - 1)
        runCatching { invalidateState() }
    }

    /** Called by the Reader engine when its `playing` state changes. A no-op after release. */
    fun setPlaying(isPlaying: Boolean) {
        if (released) return
        if (playing == isPlaying) return
        playing = isPlaying
        lastDispatchedPlaying = isPlaying
        runCatching { invalidateState() }
    }

    private fun dispatchPlay() {
        if (lastDispatchedPlaying == true) return
        lastDispatchedPlaying = true
        // A crashing listener (ViewModel) must not take the player — and
        // the MediaSession thread — down with it.
        runCatching { controlListener?.onPlayRequested() }
            .onFailure { Log.w(TAG, "onPlayRequested failed", it) }
    }

    private fun dispatchPause() {
        if (lastDispatchedPlaying == false) return
        lastDispatchedPlaying = false
        runCatching { controlListener?.onPauseRequested() }
            .onFailure { Log.w(TAG, "onPauseRequested failed", it) }
    }

    /** Play/pause arrive here (Player.play()/pause() → setPlayWhenReady). */
    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (!released) {
            if (playWhenReady) dispatchPlay() else dispatchPause()
            runCatching { invalidateState() }
        }
        return Futures.immediateFuture(null)
    }

    /**
     * Next/previous paragraph arrive here (seekToNext/seekToPrevious →
     * seekTo(index) → handleSeek). `positionMs` is ignored: paragraphs are
     * not seekable within themselves. A seek to the current index (e.g.
     * "previous" at the start of a paragraph) is a no-op.
     */
    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        if (!released && mediaItemIndex in 0 until totalParas.coerceAtLeast(1) && mediaItemIndex != paraIndex) {
            runCatching { controlListener?.onSeekToParagraphRequested(mediaItemIndex) }
                .onFailure { Log.w(TAG, "onSeekToParagraphRequested failed", it) }
        }
        if (!released) runCatching { invalidateState() }
        return Futures.immediateFuture(null)
    }

    override fun handlePrepare(): ListenableFuture<*> {
        // No media to prepare — state is always READY.
        return Futures.immediateFuture(null)
    }

    override fun handleStop(): ListenableFuture<*> {
        if (!released && playing) {
            playing = false
            lastDispatchedPlaying = false
            runCatching { controlListener?.onPauseRequested() }
                .onFailure { Log.w(TAG, "onPauseRequested (stop) failed", it) }
        }
        if (!released) runCatching { invalidateState() }
        return Futures.immediateFuture(null)
    }

    override fun handleRelease(): ListenableFuture<*> {
        // Released by the owning service (MediaSessionManager.release()).
        released = true
        return Futures.immediateFuture(null)
    }

    companion object {
        private const val TAG = "ReaderPlayer"

        /** Max paragraphs in the lock-screen playlist (see [setNowPlaying]). */
        private const val MAX_PLAYLIST_ITEMS = 2000
    }
}
