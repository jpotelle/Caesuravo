package com.kt.caesuravo.feature.reader

import com.kt.caesuravo.core.common.EnglishAppContext
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.IBinder
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps read-aloud alive while the reader activity is paused or the screen is locked, and exposes it as media: a
 * [MediaSession] so the lock screen, headset and Bluetooth buttons and the notification can play, pause and skip.
 */
@AndroidEntryPoint
class ReadAloudForegroundService : Service() {
    @Inject lateinit var narration: NarrationSessionManager
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var sessionId: String? = null
    private var mediaSession: MediaSession? = null

    // Bring the existing singleTask reader forward without issuing a playback command.
    private val returnToApp by lazy {
        packageManager.getLaunchIntentForPackage(packageName)?.let { intent ->
            PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        }
    }

    // Notification text in the language chosen in Settings (before Android 13 the system does not apply it).
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(EnglishAppContext.wrap(base))
    }

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                NotificationChannelId,
                getString(R.string.read_aloud_notification_channel),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        mediaSession = MediaSession(this, MediaSessionTag).apply {
            setSessionActivity(returnToApp)
            setCallback(
                object : MediaSession.Callback() {
                    override fun onPlay() = command(ReadAloudCommand.PLAY)

                    override fun onPause() = command(ReadAloudCommand.PAUSE)

                    override fun onSkipToNext() = command(ReadAloudCommand.NEXT)

                    override fun onSkipToPrevious() = command(ReadAloudCommand.PREVIOUS)

                    override fun onStop() = command(ReadAloudCommand.STOP)
                },
            )
            isActive = true
        }
        serviceScope.launch {
            narration.serviceState.collect { state ->
                if (state != null && state.sessionId == sessionId) {
                    publishSessionState(state)
                    startForeground(NotificationId, buildNotification(state))
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val requestedId = intent?.getStringExtra(ExtraSessionId)
        val state = narration.serviceState.value
        if (state == null) {
            startForeground(NotificationId, buildClosingNotification())
            stopSelf(startId)
            return START_NOT_STICKY
        }
        sessionId = state.sessionId
        publishSessionState(state)
        startForeground(NotificationId, buildNotification(state))
        if (state.sessionId != requestedId) return START_NOT_STICKY
        if (intent.action == ActionCommand) {
            intent.getStringExtra(ExtraCommand)
                ?.let { name -> ReadAloudCommand.entries.firstOrNull { it.name == name } }
                ?.let { narration.command(state.sessionId, it) }
        }
        val current = narration.serviceState.value
        if (current != null && current.sessionId == requestedId) {
            publishSessionState(current)
            startForeground(NotificationId, buildNotification(current))
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        sessionId?.let(narration::serviceDestroyed)
        mediaSession?.run {
            isActive = false
            release()
        }
        mediaSession = null
        super.onDestroy()
    }

    private fun command(command: ReadAloudCommand) {
        sessionId?.let { narration.command(it, command) }
    }

    private fun displayTitle(state: NarrationServiceState): String =
        state.bookTitle?.takeIf(String::isNotBlank) ?: getString(R.string.read_aloud_notification_title)

    private fun buildClosingNotification(): Notification =
        Notification.Builder(this, NotificationChannelId)
            .setSmallIcon(R.drawable.ic_notification_read_aloud)
            .setContentTitle(getString(R.string.read_aloud_notification_channel))
            .setContentText(getString(R.string.read_aloud_notification_closing))
            .setOnlyAlertOnce(true)
            .build()

    private fun publishSessionState(state: NarrationServiceState) {
        val session = mediaSession ?: return
        val title = displayTitle(state)
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, getString(R.string.read_aloud_notification_title))
                .build(),
        )
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(SessionActions)
                .setState(
                    if (state.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                    if (state.playing) 1f else 0f,
                )
                .build(),
        )
    }

    private fun buildNotification(state: NarrationServiceState): Notification {
        val playPause = when (readAloudNotificationPlaybackAction(state.playing)) {
            ReadAloudNotificationPlaybackAction.PAUSE ->
                action(state.sessionId, ReadAloudCommand.PAUSE, R.drawable.ic_notification_pause, R.string.read_aloud_notification_pause)
            ReadAloudNotificationPlaybackAction.PLAY ->
                action(state.sessionId, ReadAloudCommand.PLAY, R.drawable.ic_notification_play, R.string.read_aloud_notification_play)
        }
        val style = Notification.MediaStyle().setShowActionsInCompactView(0, 1, 2)
        mediaSession?.let { style.setMediaSession(it.sessionToken) }
        val builder = Notification.Builder(this, NotificationChannelId)
            .setSmallIcon(R.drawable.ic_notification_read_aloud)
            .setContentIntent(returnToApp)
            .setContentTitle(displayTitle(state))
            .setContentText(
                state.progressPercent?.let { getString(R.string.read_aloud_notification_progress, it) }
                    ?: getString(R.string.read_aloud_notification_text),
            )
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setOngoing(true)
            .setShowWhen(false)
            .addAction(action(state.sessionId, ReadAloudCommand.PREVIOUS, R.drawable.ic_notification_previous, R.string.read_aloud_notification_previous))
            .addAction(playPause)
            .addAction(action(state.sessionId, ReadAloudCommand.NEXT, R.drawable.ic_notification_next, R.string.read_aloud_notification_next))
            .setStyle(style)
            .setOnlyAlertOnce(true)
        state.progressPercent?.let { builder.setProgress(100, it, false) }
        return builder.build()
    }

    private fun action(sessionId: String, command: ReadAloudCommand, @DrawableRes icon: Int, @StringRes label: Int): Notification.Action {
        val intent = commandIntent(this, sessionId, command)
        val pending = PendingIntent.getService(
            this,
            CommandRequestCodeBase + command.ordinal,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Action.Builder(Icon.createWithResource(this, icon), getString(label), pending).build()
    }

    companion object {
        internal fun show(context: Context, sessionId: String) {
            val intent = Intent(context, ReadAloudForegroundService::class.java)
                .setAction(ActionUpdate)
                .putExtra(ExtraSessionId, sessionId)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ReadAloudForegroundService::class.java))
        }

        internal fun commandIntent(context: Context, sessionId: String, command: ReadAloudCommand): Intent =
            Intent(context, ReadAloudForegroundService::class.java)
                .setAction(ActionCommand)
                .setData(Uri.Builder().scheme("caesuravo-narration").authority(sessionId).appendPath(command.name).build())
                .putExtra(ExtraSessionId, sessionId)
                .putExtra(ExtraCommand, command.name)

        private const val NotificationChannelId = "read_aloud"
        private const val NotificationId = 4_201
        private const val CommandRequestCodeBase = 4_210
        private const val MediaSessionTag = "CaesuravoReadAloud"
        private const val ActionUpdate = "com.caesuravo.feature.reader.action.UPDATE_READ_ALOUD"
        private const val ActionCommand = "com.caesuravo.feature.reader.action.READ_ALOUD_COMMAND"
        private const val ExtraSessionId = "session_id"
        private const val ExtraCommand = "command"
        private const val SessionActions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_STOP
    }
}

internal enum class ReadAloudNotificationPlaybackAction { PLAY, PAUSE }

internal fun readAloudNotificationPlaybackAction(playing: Boolean): ReadAloudNotificationPlaybackAction =
    if (playing) ReadAloudNotificationPlaybackAction.PAUSE else ReadAloudNotificationPlaybackAction.PLAY

/** What the notification, lock screen or a headset asks read-aloud to do. */
internal enum class ReadAloudCommand { PLAY, PAUSE, NEXT, PREVIOUS, STOP }
