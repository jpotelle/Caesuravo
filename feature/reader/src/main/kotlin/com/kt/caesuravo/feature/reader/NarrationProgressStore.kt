package com.kt.caesuravo.feature.reader

import android.content.Context

internal data class NarrationProgress(
    val currentLocator: String? = null,
    val currentOrder: Long = -1L,
    val furthestLocator: String? = null,
    val furthestOrder: Long = -1L,
    val lastActivityAt: Long = 0L,
)

/** Durable per-book narration checkpoints, separate from the visual reader locator. */
internal class NarrationProgressStore(context: Context) {
    private val preferences = context.getSharedPreferences("reader_narration_progress", Context.MODE_PRIVATE)

    @Synchronized
    fun load(bookKey: String): NarrationProgress {
        val prefix = "$bookKey."
        return NarrationProgress(
            currentLocator = preferences.getString(prefix + "currentLocator", null),
            currentOrder = preferences.getLong(prefix + "currentOrder", -1L),
            furthestLocator = preferences.getString(prefix + "furthestLocator", null),
            furthestOrder = preferences.getLong(prefix + "furthestOrder", -1L),
            lastActivityAt = preferences.getLong(prefix + "lastActivityAt", 0L),
        )
    }

    @Synchronized
    fun record(bookKey: String, locator: String?, order: Long) {
        record(bookKey, locator, order, System.currentTimeMillis())
    }

    @Synchronized
    internal fun record(bookKey: String, locator: String?, order: Long, activityAt: Long) {
        if (locator.isNullOrBlank()) return
        val previous = load(bookKey)
        val furthest = if (order >= previous.furthestOrder) {
            locator to order
        } else {
            previous.furthestLocator to previous.furthestOrder
        }
        val prefix = "$bookKey."
        preferences.edit()
            .putString(prefix + "currentLocator", locator)
            .putLong(prefix + "currentOrder", order)
            .putLong(prefix + "lastActivityAt", activityAt)
            .apply {
                if (furthest.first == null) remove(prefix + "furthestLocator")
                else putString(prefix + "furthestLocator", furthest.first)
                putLong(prefix + "furthestOrder", furthest.second)
            }
            .apply()
    }
}
