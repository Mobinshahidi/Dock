package com.nousresearch.dock.ui

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.nousresearch.dock.ui.theme.Dock
import com.nousresearch.dock.ui.theme.DockType

sealed class Screen(val route: String) {
    data object Home : Screen("home")
    data object Pages : Screen("pages")
    data object Clock : Screen("clock")
    data object Photos : Screen("photos")
    data object Widgets : Screen("widgets")
    data object System : Screen("system")
}

/**
 * Navigation scaffold — every destination is a real redesign screen.
 * [initialRoute] lets an external entry point (the screensaver's "+" button)
 * land straight on a screen.
 */
@Composable
fun AppNavHost(initialRoute: String? = null) {
    val nav = rememberNavController()
    LaunchedEffect(initialRoute) {
        if (initialRoute != null) nav.navigate(initialRoute)
    }
    NavHost(
        navController = nav,
        startDestination = Screen.Home.route,
        // Clean push navigation: new screen slides in from the right while the
        // old one slides out left — no crossfade "merge" flash.
        enterTransition = { slideInHorizontally(initialOffsetX = { it }) + fadeIn() },
        exitTransition = { slideOutHorizontally(targetOffsetX = { -it }) + fadeOut() },
        popEnterTransition = { slideInHorizontally(initialOffsetX = { -it }) + fadeIn() },
        popExitTransition = { slideOutHorizontally(targetOffsetX = { it }) + fadeOut() },
    ) {
        composable(Screen.Home.route) { HomeScreen(nav = nav) }
        composable(Screen.Pages.route) {
            PagesScreen(nav = nav)
        }
        composable(
            route = "page_detail/{id}",
            arguments = listOf(navArgument("id") { type = NavType.StringType }),
        ) { entry ->
            PageDetailScreen(pageId = entry.arguments?.getString("id") ?: "w1", nav = nav)
        }
        composable("editor") {
            EditorScreen(nav)
        }
        composable(Screen.Clock.route) {
            ClockScreen(nav = nav)
        }
        composable("clock_colors") {
            ClockColorsScreen(nav = nav)
        }
        composable("clock_shape") {
            ClockShapeScreen(nav = nav)
        }
        composable(Screen.Photos.route) {
            PhotosScreen(nav = nav)
        }
        composable(Screen.System.route) {
            SystemScreen(nav = nav)
        }
    }
}
