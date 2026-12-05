package com.kt.caesuravo.app.navigation

import kotlinx.serialization.serializer
import kotlin.test.Test
import kotlin.test.assertEquals

class RouteSerialNameCompatibilityTest {
    @Test
    fun navigationRouteSerialNamesRemainStable() {
        val expected = listOf(
            "com.vayana.app.navigation.TopLevelRoute",
            "com.vayana.app.navigation.TopLevelRoute.ReadingDesk",
            "com.vayana.app.navigation.TopLevelRoute.Library",
            "com.vayana.app.navigation.TopLevelRoute.Notes",
            "com.vayana.app.navigation.TopLevelRoute.Statistics",
            "com.vayana.app.navigation.SettingsRoute",
            "com.vayana.app.navigation.HelpRoute",
            "com.vayana.app.navigation.DiagnosticsRoute",
            "com.vayana.app.navigation.DataUsageRoute",
            "com.vayana.app.navigation.PrivacyRoute",
            "com.vayana.app.navigation.SearchRoute",
            "com.vayana.app.navigation.RecentlyDeletedRoute",
            "com.vayana.app.navigation.VocabularyReviewRoute",
            "com.vayana.app.navigation.LearnWordsRoute",
            "com.vayana.app.navigation.HighlightReviewRoute",
            "com.vayana.app.navigation.ShelvesRoute",
            "com.vayana.app.navigation.OfflineBooksRoute",
            "com.vayana.app.navigation.GutenbergRoute",
            "com.vayana.app.navigation.OpdsCatalogsRoute",
            "com.vayana.app.navigation.OpdsBrowseRoute",
            "com.vayana.app.navigation.ShelfDetailRoute",
            "com.vayana.app.navigation.SeriesFolderRoute",
            "com.vayana.app.navigation.BookDetailRoute",
            "com.vayana.app.navigation.BookNotesRoute",
            "com.vayana.app.navigation.ReaderRoute",
        )
        val actual = listOf(
            serializer<TopLevelRoute>().descriptor.serialName,
            serializer<TopLevelRoute.ReadingDesk>().descriptor.serialName,
            serializer<TopLevelRoute.Library>().descriptor.serialName,
            serializer<TopLevelRoute.Notes>().descriptor.serialName,
            serializer<TopLevelRoute.Statistics>().descriptor.serialName,
            serializer<SettingsRoute>().descriptor.serialName,
            serializer<HelpRoute>().descriptor.serialName,
            serializer<DiagnosticsRoute>().descriptor.serialName,
            serializer<DataUsageRoute>().descriptor.serialName,
            serializer<PrivacyRoute>().descriptor.serialName,
            serializer<SearchRoute>().descriptor.serialName,
            serializer<RecentlyDeletedRoute>().descriptor.serialName,
            serializer<VocabularyReviewRoute>().descriptor.serialName,
            serializer<LearnWordsRoute>().descriptor.serialName,
            serializer<HighlightReviewRoute>().descriptor.serialName,
            serializer<ShelvesRoute>().descriptor.serialName,
            serializer<OfflineBooksRoute>().descriptor.serialName,
            serializer<GutenbergRoute>().descriptor.serialName,
            serializer<OpdsCatalogsRoute>().descriptor.serialName,
            serializer<OpdsBrowseRoute>().descriptor.serialName,
            serializer<ShelfDetailRoute>().descriptor.serialName,
            serializer<SeriesFolderRoute>().descriptor.serialName,
            serializer<BookDetailRoute>().descriptor.serialName,
            serializer<BookNotesRoute>().descriptor.serialName,
            serializer<ReaderRoute>().descriptor.serialName,
        )

        assertEquals(expected, actual)
    }
}
