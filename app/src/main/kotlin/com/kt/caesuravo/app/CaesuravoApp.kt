package com.kt.caesuravo.app

import android.app.Application
import android.content.Context
import androidx.work.WorkManager
import com.kt.caesuravo.core.common.EnglishAppContext
import com.kt.caesuravo.core.common.ApplicationScope
import com.kt.caesuravo.core.common.runCatchingCancellable
import com.kt.caesuravo.core.diagnostics.CrashReporter
import com.kt.caesuravo.core.filesystem.StorageMaintenance
import com.kt.caesuravo.core.homelibrary.HomeLibrarySync
import com.kt.caesuravo.feature.library.PhysicalReadingTimerNotification
import dagger.hilt.android.HiltAndroidApp
import android.app.NotificationManager
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@HiltAndroidApp
class CaesuravoApp : Application() {

    @Inject lateinit var crashReporter: CrashReporter
    @Inject lateinit var storageMaintenance: StorageMaintenance
    @Inject lateinit var appShortcuts: AppShortcuts
    @Inject lateinit var notebookExport: com.kt.caesuravo.feature.notes.AutomaticNotebookExport
    @Inject lateinit var epubContentIndex: com.kt.caesuravo.feature.search.EpubContentIndex
    @Inject lateinit var homeLibrarySync: HomeLibrarySync
    @Inject lateinit var physicalReadingTimerNotification: PhysicalReadingTimerNotification
    @Inject lateinit var appDataUsageHistory: com.kt.caesuravo.feature.settings.AppDataUsageHistory
    @Inject lateinit var settingsRepository: com.kt.caesuravo.core.datastore.settings.SettingsRepository
    @Inject lateinit var localDeviceName: com.kt.caesuravo.core.database.repository.LocalDeviceName
    @Inject @ApplicationScope lateinit var applicationScope: CoroutineScope

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(EnglishAppContext.wrap(base))
    }

    override fun onCreate() {
        super.onCreate()
        // Reading sessions keep the local device label used by reading statistics.
        applicationScope.launch {
            settingsRepository.snapshot.collect { localDeviceName.value = it.deviceName.trim().ifBlank { null } }
        }
        cancelObsoleteGitHubSyncWork()
        cancelObsoleteReadingReminderWork()
        crashReporter.install()
        appShortcuts.start()
        physicalReadingTimerNotification.start()
        homeLibrarySync.start()
        notebookExport.start()
        applicationScope.launch { delay(StorageMaintenanceDelayMillis); epubContentIndex.start() }
        // Housekeeping waits until launch has settled, so it never competes with the first screen.
        applicationScope.launch {
            delay(StorageMaintenanceDelayMillis)
            runCatchingCancellable { storageMaintenance.runIfDue() }
        }
        // Saves the app's daily Wi-Fi and mobile use on this device before Android ages its own history out.
        applicationScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            delay(StorageMaintenanceDelayMillis)
            runCatchingCancellable { appDataUsageHistory.update() }
        }
    }

    private fun cancelObsoleteGitHubSyncWork() {
        val workManager = WorkManager.getInstance(this)
        workManager.cancelUniqueWork(BackgroundFullSyncWorkName)
        workManager.cancelUniqueWork(BackgroundFullSyncRetryWorkName)
        workManager.cancelUniqueWork(ReadingStateSyncWorkName)
        getSharedPreferences(BackgroundFullSyncPreferences, Context.MODE_PRIVATE).edit().clear().apply()
        getSharedPreferences(PendingReadingStatePreferences, Context.MODE_PRIVATE).edit().clear().apply()
    }

    private fun cancelObsoleteReadingReminderWork() {
        val workManager = WorkManager.getInstance(this)
        workManager.cancelUniqueWork(ReadingReminderWorkName)
        workManager.cancelUniqueWork(BorrowReminderWorkName)
        getSystemService(NotificationManager::class.java)?.deleteNotificationChannel(ReminderChannelId)
    }
}

private const val StorageMaintenanceDelayMillis = 15_000L
private const val BackgroundFullSyncWorkName = "library.background_full_sync"
private const val BackgroundFullSyncRetryWorkName = "library.background_full_sync.retry"
private const val ReadingStateSyncWorkName = "reading-state-upload"
private const val BackgroundFullSyncPreferences = "background_full_sync"
private const val PendingReadingStatePreferences = "pending_reading_state_sync"
private const val ReadingReminderWorkName = "reminders.reading"
private const val BorrowReminderWorkName = "reminders.borrowed"
private const val ReminderChannelId = "reminders"
