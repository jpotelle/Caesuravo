package com.kt.caesuravo.app.navigation

import com.kt.caesuravo.core.datastore.settings.NavigationMode
import com.kt.caesuravo.core.designsystem.theme.DisplayProfile

enum class NavigationPresentation {
    Hidden,
    Rail,
    BottomBar,
    FloatingBar,
}

fun resolveNavigationPresentation(
    showNavigation: Boolean,
    useNavigationRail: Boolean,
    displayProfile: DisplayProfile,
    navigationMode: NavigationMode,
): NavigationPresentation = when {
    !showNavigation -> NavigationPresentation.Hidden
    useNavigationRail -> NavigationPresentation.Rail
    displayProfile == DisplayProfile.E_INK && navigationMode == NavigationMode.BOTTOM_BAR ->
        NavigationPresentation.BottomBar
    navigationMode == NavigationMode.FLOATING_BAR -> NavigationPresentation.FloatingBar
    else -> NavigationPresentation.BottomBar
}
