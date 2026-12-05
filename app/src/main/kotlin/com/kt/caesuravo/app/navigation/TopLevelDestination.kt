package com.kt.caesuravo.app.navigation

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import com.kt.caesuravo.core.resources.R
import kotlin.reflect.KClass
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Bottom nav is 3 tabs (Desk / Notes / Statistics), matching every bottom-nav mock in
 * `Design/ui_reference/` — see docs/DECISIONS.md ("Bottom nav is 3 tabs, not 4").
 * Search and Settings are reached from within a screen, not from the bar.
 */
@Serializable
@SerialName("com.vayana.app.navigation.TopLevelRoute")
sealed interface TopLevelRoute {
    @Serializable
    @SerialName("com.vayana.app.navigation.TopLevelRoute.ReadingDesk")
    data object ReadingDesk : TopLevelRoute

    @Serializable
    @SerialName("com.vayana.app.navigation.TopLevelRoute.Library")
    data object Library : TopLevelRoute

    @Serializable
    @SerialName("com.vayana.app.navigation.TopLevelRoute.Notes")
    data object Notes : TopLevelRoute

    @Serializable
    @SerialName("com.vayana.app.navigation.TopLevelRoute.Statistics")
    data object Statistics : TopLevelRoute
}

@Serializable
@SerialName("com.vayana.app.navigation.SettingsRoute")
data object SettingsRoute

@Serializable
@SerialName("com.vayana.app.navigation.HelpRoute")
data object HelpRoute

@Serializable
@SerialName("com.vayana.app.navigation.DiagnosticsRoute")
data object DiagnosticsRoute

@Serializable
@SerialName("com.vayana.app.navigation.DataUsageRoute")
data object DataUsageRoute

@Serializable
@SerialName("com.vayana.app.navigation.PrivacyRoute")
data object PrivacyRoute

@Serializable
@SerialName("com.vayana.app.navigation.SearchRoute")
data object SearchRoute

@Serializable
@SerialName("com.vayana.app.navigation.RecentlyDeletedRoute")
data object RecentlyDeletedRoute

@Serializable
@SerialName("com.vayana.app.navigation.VocabularyReviewRoute")
data object VocabularyReviewRoute

@Serializable
@SerialName("com.vayana.app.navigation.LearnWordsRoute")
data object LearnWordsRoute

@Serializable
@SerialName("com.vayana.app.navigation.HighlightReviewRoute")
data object HighlightReviewRoute

@Serializable
@SerialName("com.vayana.app.navigation.ShelvesRoute")
data object ShelvesRoute

@Serializable
@SerialName("com.vayana.app.navigation.OfflineBooksRoute")
data object OfflineBooksRoute

@Serializable
@SerialName("com.vayana.app.navigation.GutenbergRoute")
data object GutenbergRoute

@Serializable
@SerialName("com.vayana.app.navigation.OpdsCatalogsRoute")
data object OpdsCatalogsRoute

@Serializable
@SerialName("com.vayana.app.navigation.OpdsBrowseRoute")
data class OpdsBrowseRoute(val catalogId: String)

@Serializable
@SerialName("com.vayana.app.navigation.ShelfDetailRoute")
data class ShelfDetailRoute(val shelfId: Long)

@Serializable
@SerialName("com.vayana.app.navigation.SeriesFolderRoute")
data class SeriesFolderRoute(val seriesKey: String)

@Serializable
@SerialName("com.vayana.app.navigation.BookDetailRoute")
data class BookDetailRoute(
    val bookId: Long,
    val transitionSource: String? = null,
    /** Opens straight into the Goodreads picker, e.g. for a book just added without a file. */
    val openGoodreads: Boolean = false,
)

/** The Notes screen opened straight on one book's notes, from that book's details. */
@Serializable
@SerialName("com.vayana.app.navigation.BookNotesRoute")
data class BookNotesRoute(val bookId: Long)

enum class TopLevelDestination(
    val route: TopLevelRoute,
    val routeClass: KClass<out TopLevelRoute>,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    @param:StringRes val labelRes: Int,
) {
    LIBRARY(
        route = TopLevelRoute.ReadingDesk,
        routeClass = TopLevelRoute.ReadingDesk::class,
        selectedIcon = Icons.Filled.AutoStories,
        unselectedIcon = Icons.Outlined.AutoStories,
        labelRes = R.string.nav_reading_desk,
    ),
    NOTES(
        route = TopLevelRoute.Notes,
        routeClass = TopLevelRoute.Notes::class,
        selectedIcon = Icons.Filled.EditNote,
        unselectedIcon = Icons.Outlined.EditNote,
        labelRes = R.string.nav_notes,
    ),
    STATISTICS(
        route = TopLevelRoute.Statistics,
        routeClass = TopLevelRoute.Statistics::class,
        selectedIcon = Icons.Filled.BarChart,
        unselectedIcon = Icons.Outlined.BarChart,
        labelRes = R.string.nav_statistics,
    ),
}

/** Keeps the owning tab selected while the user is within one of its secondary screens. */
internal fun NavDestination.isSelectedFor(destination: TopLevelDestination): Boolean = when (destination) {
    TopLevelDestination.LIBRARY ->
        hasRoute(TopLevelRoute.ReadingDesk::class) ||
            hasRoute(TopLevelRoute.Library::class) ||
            hasRoute(SettingsRoute::class) ||
            hasRoute(HelpRoute::class) ||
            hasRoute(DiagnosticsRoute::class) ||
            hasRoute(DataUsageRoute::class) ||
            hasRoute(PrivacyRoute::class) ||
            hasRoute(SearchRoute::class) ||
            hasRoute(RecentlyDeletedRoute::class) ||
            hasRoute(ShelvesRoute::class) ||
            hasRoute(OfflineBooksRoute::class) ||
            hasRoute(GutenbergRoute::class) ||
            hasRoute(OpdsCatalogsRoute::class) ||
            hasRoute(OpdsBrowseRoute::class) ||
            hasRoute(ShelfDetailRoute::class) ||
            hasRoute(SeriesFolderRoute::class) ||
            hasRoute(BookDetailRoute::class)
    TopLevelDestination.NOTES -> hasRoute(TopLevelRoute.Notes::class)
    TopLevelDestination.STATISTICS ->
        hasRoute(TopLevelRoute.Statistics::class) ||
            hasRoute(VocabularyReviewRoute::class) ||
            hasRoute(LearnWordsRoute::class) ||
            hasRoute(HighlightReviewRoute::class)
}
