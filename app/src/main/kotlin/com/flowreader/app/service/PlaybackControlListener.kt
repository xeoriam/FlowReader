package com.flowreader.app.service

/**
 * Lock-screen / headphone-remote commands, delivered from the MediaSession
 * to the Reader engine (ARCHITECTURE.md §4.4).
 *
 * The ReaderViewModel implements this and registers itself in
 * `FlowReaderApp.container.playbackControlListener`. All callbacks must be
 * idempotent: the same user tap may be delivered through more than one
 * path, so a duplicate call must be a no-op when the state already matches.
 *
 * Previous/next track = previous/next **paragraph** (spec §4.4 — paragraphs,
 * not chapters). The player models the chapter as a playlist of one item
 * per paragraph, so a skip arrives as [onSeekToParagraphRequested] with the
 * target paragraph index.
 */
interface PlaybackControlListener {
    fun onPlayRequested()
    fun onPauseRequested()
    fun onSeekToParagraphRequested(paraIndex: Int)
}
