package com.kt.caesuravo.feature.reader

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** The session already owns audio focus, the foreground service and the media controls. */
internal class AndroidOpusOutput(private val context: Context) {
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private val cache = RecordingCache(context.cacheDir)
    private var playback: Job? = null

    fun play(items: List<RecordedItem>, rate: Float, pitch: Float, listener: SpeechOutput.Listener) {
        stop()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var cursor: RecordingCursor? = null
            var player: ExoPlayer? = null
            try {
                val decoder = ExoPlayer.Builder(context).build()
                player = decoder
                decoder.setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), false)
                decoder.playbackParameters = PlaybackParameters(rate, pitch)
                for (parts in recordingWindows(items)) {
                    ensureActive()
                    val window = RecordingCursor(parts)
                    cursor = window
                    val file = cache.open(items.first().speech.archive, parts.first().clip.audioEntry)
                    val bounds = MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(window.startMs).setEndPositionMs(window.endMs).build()
                    decoder.setMediaItem(MediaItem.Builder().setUri(Uri.fromFile(file))
                        .setClippingConfiguration(bounds).build())
                    decoder.prepare()
                    decoder.play()
                    while (true) {
                        ensureActive()
                        decoder.playerError?.let { throw it }
                        val ended = decoder.playbackState == Player.STATE_ENDED
                        if (decoder.isPlaying || ended) {
                            val position = decoder.currentPosition
                            // A truncated recording must not complete every remaining checkpoint.
                            if (ended) check(position + 50 >= window.endMs - window.startMs)
                            window.advance(position, ended, listener)
                        }
                        if (ended) break
                        delay(20)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e("AndroidOpusOutput", "Embedded narration failed", error)
                val id = cursor?.currentId ?: items.first().id
                listener.onFailed(id, speechPlaybackGeneration(id), null)
            } finally {
                player?.release()
            }
        }
        playback = job
        job.start()
    }

    fun stop() {
        playback?.cancel()
        playback = null
    }

    fun clear() {
        stop()
        cache.clear()
    }
}
