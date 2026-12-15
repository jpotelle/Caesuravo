package com.kt.caesuravo.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.kt.caesuravo.core.common.EnglishAppContext
import com.kt.caesuravo.core.designsystem.theme.EinkPageKeys
import com.kt.caesuravo.core.homelibrary.HomeLibrarySync
import com.kt.caesuravo.core.designsystem.theme.pageKeyDirection
import com.kt.caesuravo.core.common.IncomingBookFiles
import com.kt.caesuravo.core.common.incomingBookUris
import com.kt.caesuravo.feature.library.PhysicalReadingTimerNotification
import com.kt.caesuravo.feature.library.PhysicalReadingTimerController
import com.kt.caesuravo.feature.library.PhysicalReadingTimerService
import com.kt.caesuravo.feature.library.PhysicalTimerPhase
import com.kt.caesuravo.feature.reader.NarrationSessionManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var incomingBookFiles: IncomingBookFiles
    @Inject lateinit var openBookRequests: OpenBookRequests
    @Inject lateinit var shortcutRequests: ShortcutRequests
    @Inject lateinit var homeLibrarySync: HomeLibrarySync
    @Inject lateinit var physicalReadingTimer: PhysicalReadingTimerController
    @Inject lateinit var physicalReadingTimerNotification: PhysicalReadingTimerNotification
    @Inject lateinit var narrationSessions: NarrationSessionManager

    private var notificationPermissionSession: String? = null
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) physicalReadingTimerNotification.refresh()
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(EnglishAppContext.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        notificationPermissionSession = savedInstanceState?.getString(NotificationPermissionSessionKey)
        enableEdgeToEdge()
        // A recreated activity (rotation, process restore) still holds the original intent; it was handled already.
        if (savedInstanceState == null) handleIncoming(intent)
        setContent {
            CaesuravoAppRoot()
        }
        // Runs while the activity exists, even stopped (screen off), so an expired listening session still closes it.
        lifecycleScope.launch { narrationSessions.sessionExpirations.collect { finish() } }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                physicalReadingTimer.session.collect { timer ->
                    val active = timer?.takeIf {
                        it.phase == PhysicalTimerPhase.RUNNING || it.phase == PhysicalTimerPhase.PAUSED
                    } ?: return@collect
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                        notificationPermissionSession != active.syncId
                    ) {
                        notificationPermissionSession = active.syncId
                        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(NotificationPermissionSessionKey, notificationPermissionSession)
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        // Back in front: pick up anything Home Library changed meanwhile (a cheap /info check first).
        homeLibrarySync.onForeground()
    }

    // The hardware page buttons of an e-reader page the list on screen. Only while such a list exists: the reader turns
    // its own pages and gets the key untouched.
    @SuppressLint("RestrictedApi") // Activity's public key dispatch override is required for hardware page keys.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val direction = pageKeyDirection(event.keyCode)
        if (direction == null || !EinkPageKeys.hasHandler) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) EinkPageKeys.dispatch(direction)
        return true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncoming(intent)
    }

    private fun handleIncoming(intent: Intent) {
        if (PhysicalReadingTimerService.isFinishRequest(intent)) {
            shortcutRequests.offer(ShortcutDestination.LIBRARY)
            lifecycleScope.launch { physicalReadingTimer.stop() }
            return
        }
        val passage = intent.data?.toString()?.let { com.kt.caesuravo.core.common.parsePassageLink(it) }
        if (intent.action == Intent.ACTION_VIEW && passage != null) {
            openBookRequests.offer(OpenBookRequest(bookSyncId = passage.bookSyncId, annotationSyncId = passage.annotationSyncId))
            return
        }
        when (intent.action) {
            AppRuntimeIdentifiers.openBookAction ->
                intent.getLongExtra(AppRuntimeIdentifiers.bookIdExtra, NoBook).takeIf { it != NoBook }?.let { bookId ->
                    openBookRequests.offer(
                        OpenBookRequest(bookId),
                    )
                }
            AppShortcuts.ActionFreeBooks -> shortcutRequests.offer(ShortcutDestination.FREE_BOOKS)
            AppShortcuts.ActionSearch -> shortcutRequests.offer(ShortcutDestination.SEARCH)
            else -> incomingBookFiles.offer(intent.incomingBookUris())
        }
    }
}

private const val NoBook = -1L
private const val NotificationPermissionSessionKey = "notification_permission_session"
