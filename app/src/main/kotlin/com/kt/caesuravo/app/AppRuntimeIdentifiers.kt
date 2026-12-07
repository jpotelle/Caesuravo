package com.kt.caesuravo.app

internal object AppRuntimeIdentifiers {
    private val applicationId = BuildConfig.APPLICATION_ID

    val openBookAction = "$applicationId.OPEN_BOOK"
    val bookIdExtra = "$applicationId.extra.BOOK_ID"
    val freeBooksAction = "$applicationId.FREE_BOOKS"
    val searchAction = "$applicationId.SEARCH"
}
