package com.kt.caesuravo.app

import android.net.Uri

internal object AppRuntimeIdentifiers {
    private val applicationId = BuildConfig.APPLICATION_ID

    val readingWidgetAuthority = "$applicationId.readingwidget"
    val readingWidgetSnapshotUri: Uri = contentUri("v1", "snapshot")

    val openBookAction = "$applicationId.OPEN_BOOK"
    val bookIdExtra = "$applicationId.extra.BOOK_ID"
    val freeBooksAction = "$applicationId.FREE_BOOKS"
    val searchAction = "$applicationId.SEARCH"
    val statisticsAction = "$applicationId.STATISTICS"
    fun readingWidgetCoverUri(key: String): Uri = contentUri("v1", "cover", key)

    private fun contentUri(vararg pathSegments: String): Uri =
        Uri.Builder().scheme("content").authority(readingWidgetAuthority).apply {
            pathSegments.forEach(::appendPath)
        }.build()
}
