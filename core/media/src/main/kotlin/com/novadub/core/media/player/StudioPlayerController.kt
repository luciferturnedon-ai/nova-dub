package com.novadub.core.media.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class StudioPlaybackState(
    val loadedUri: String? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val isMuted: Boolean = false,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val errorMessage: String? = null
)

/**
 * Lifecycle-safe wrapper around Android Media3 ExoPlayer shared across Preview,
 * Dubbing Workspace, Transcript Editor, and Multi-Track Timeline screens.
 */
class StudioPlayerController(context: Context) {
    private val appContext = context.applicationContext
    private var _exoPlayer: ExoPlayer? = null
    private var pendingSeekPositionMs: Long? = null

    val exoPlayer: ExoPlayer
        get() = _exoPlayer ?: ExoPlayer.Builder(appContext).build().also { player ->
            player.addListener(listener)
            _exoPlayer = player
        }

    private val _state = MutableStateFlow(StudioPlaybackState())
    val state: StateFlow<StudioPlaybackState> = _state.asStateFlow()

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying) }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val player = _exoPlayer ?: return
            if (playbackState == Player.STATE_READY) {
                pendingSeekPositionMs?.let { pending ->
                    pendingSeekPositionMs = null
                    val max = player.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                    val clamped = pending.coerceIn(0L, max)
                    player.seekTo(clamped)
                }
            }
            _state.update {
                it.copy(
                    isBuffering = playbackState == Player.STATE_BUFFERING,
                    durationMs = player.duration.coerceAtLeast(0L),
                    currentPositionMs = player.currentPosition.coerceAtLeast(0L)
                )
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            _state.update {
                it.copy(videoWidth = videoSize.width, videoHeight = videoSize.height)
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val readableMessage = when (error.errorCode) {
                PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
                    "Source video could not be found. Relink the file using Storage Access Framework."
                PlaybackException.ERROR_CODE_IO_NO_PERMISSION ->
                    "Read permission for this video expired. Please relink it to restore access."
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
                    "This tablet's hardware decoder does not support the video codec."
                else -> error.localizedMessage ?: "Unable to play video."
            }
            _state.update { it.copy(errorMessage = readableMessage, isPlaying = false, isBuffering = false) }
        }
    }

    fun loadUri(uriString: String) {
        if (_state.value.loadedUri == uriString && _state.value.errorMessage == null) {
            return
        }
        val player = exoPlayer
        val preservedSeek = pendingSeekPositionMs
        _state.update {
            it.copy(
                loadedUri = uriString,
                errorMessage = null,
                isBuffering = true,
                currentPositionMs = preservedSeek?.coerceAtLeast(0L) ?: 0L,
                durationMs = 0L
            )
        }
        try {
            player.setMediaItem(MediaItem.fromUri(Uri.parse(uriString)))
            player.prepare()
            player.playWhenReady = false
        } catch (ex: Exception) {
            _state.update {
                it.copy(
                    errorMessage = ex.message ?: "Failed to load media URI.",
                    isBuffering = false
                )
            }
        }
    }

    fun refreshPosition() {
        val player = _exoPlayer ?: return
        _state.update {
            it.copy(
                currentPositionMs = player.currentPosition.coerceAtLeast(0L),
                durationMs = player.duration.coerceAtLeast(it.durationMs)
            )
        }
    }

    fun togglePlayPause() {
        val player = _exoPlayer ?: return
        if (player.isPlaying) {
            player.pause()
        } else {
            if (player.playbackState == Player.STATE_ENDED) {
                player.seekTo(0L)
            }
            player.play()
        }
    }

    fun pause() {
        _exoPlayer?.pause()
    }

    /**
     * Ensures [uriString] (if provided) is loaded, then seeks accurately in milliseconds.
     * If ExoPlayer is not yet initialized or prepared, queues the seek and applies it on STATE_READY.
     */
    fun seekToWithUri(uriString: String?, positionMs: Long) {
        val safeTarget = positionMs.coerceAtLeast(0L)
        if (!uriString.isNullOrBlank() && (_exoPlayer == null || _state.value.loadedUri != uriString || _state.value.errorMessage != null)) {
            pendingSeekPositionMs = safeTarget
            loadUri(uriString)
            return
        }
        seekTo(safeTarget)
    }

    fun seekTo(positionMs: Long) {
        val safeTarget = positionMs.coerceAtLeast(0L)
        val player = _exoPlayer
        if (player == null || player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_BUFFERING) {
            pendingSeekPositionMs = safeTarget
            _state.update { it.copy(currentPositionMs = safeTarget) }
            return
        }
        pendingSeekPositionMs = null
        val max = player.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        val target = safeTarget.coerceIn(0L, max)
        player.seekTo(target)
        _state.update { it.copy(currentPositionMs = target) }
    }

    fun seekRelative(deltaMs: Long) {
        val current = _exoPlayer?.currentPosition ?: _state.value.currentPositionMs
        seekTo(current + deltaMs)
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        _exoPlayer?.playbackParameters = PlaybackParameters(clamped)
        _state.update { it.copy(playbackSpeed = clamped) }
    }

    fun toggleMute() {
        val player = _exoPlayer ?: return
        val nextMuted = !_state.value.isMuted
        player.volume = if (nextMuted) 0f else 1f
        _state.update { it.copy(isMuted = nextMuted) }
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }

    fun release() {
        pendingSeekPositionMs = null
        _exoPlayer?.removeListener(listener)
        _exoPlayer?.release()
        _exoPlayer = null
        _state.value = StudioPlaybackState()
    }
}
