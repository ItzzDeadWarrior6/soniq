package com.itzfallenme.katmusic.data.soniq

import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.util.Collections
import java.util.WeakHashMap
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Whether playback is allowed, for the whole process. Only an answer from the server (or the
 * encrypted copy of one) unlocks it. A failed request never changes it.
 */
object Licence {
    val active = MutableStateFlow(false)

    /** Non-null while the licence has ended but the song that was playing is being allowed to finish. */
    val ending = MutableStateFlow<Block?>(null)

    /** A song started or changed: the moment to look at expiry and, if old, ask the server again. */
    var onPlaybackBoundary: (() -> Unit)? = null

    /** Playback that runs outside the guarded players (Google Cast). */
    var onLocked: (() -> Unit)? = null

    private val players = Collections.newSetFromMap(WeakHashMap<Player, Boolean>())
    private val finishing = HashMap<Player, String?>()
    private val main by lazy { Handler(Looper.getMainLooper()) }

    private fun onMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else main.post(action)
    }

    /** Every audio player passes through here, so media keys, widgets and file opening are covered. */
    fun guard(player: Player) {
        players.add(player)
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && player in finishing) {
                    finished(player)
                    return
                }
                if (!playWhenReady) return
                onPlaybackBoundary?.invoke()
                if (!active.value && !isFinishingSong(player)) player.pause()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (player.playWhenReady && active.value) onPlaybackBoundary?.invoke()
                if (active.value) return
                if (player in finishing) {
                    if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT || mediaItem?.mediaId != finishing[player]) {
                        finished(player)
                        player.pause()
                    }
                } else if (player.playWhenReady) {
                    player.pause()
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (player in finishing && (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE)) {
                    finished(player)
                }
            }
        })
    }

    private fun isFinishingSong(player: Player) =
        player in finishing && player.currentMediaItem?.mediaId == finishing[player]

    private fun finished(player: Player) {
        finishing.remove(player)
        (player as? ExoPlayer)?.pauseAtEndOfMediaItems = false
        if (finishing.isEmpty()) ending.value = null
    }

    fun unlock() = onMain {
        finishing.keys.toList().forEach { (it as? ExoPlayer)?.pauseAtEndOfMediaItems = false }
        finishing.clear()
        ending.value = null
        active.value = true
    }

    /** With [letFinish], whatever is audible now plays to its end and nothing new can start. */
    fun lock(reason: Block, letFinish: Boolean) = onMain {
        if (ending.value != null && letFinish) return@onMain
        active.value = false
        finishing.clear()
        players.toList().forEach { player ->
            val audible = player.playWhenReady &&
                (player.isPlaying || player.playbackState == Player.STATE_BUFFERING)
            if (letFinish && audible) {
                finishing[player] = player.currentMediaItem?.mediaId
                (player as? ExoPlayer)?.pauseAtEndOfMediaItems = true
            } else {
                player.pause()
            }
        }
        ending.value = if (finishing.isEmpty()) null else reason
        onLocked?.invoke()
    }
}
