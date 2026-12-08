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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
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
 * Navigation scaffold. Pages + Page Detail are live; the other sections show
 * a styled placeholder that can open the classic settings until their phases land.
 */
@Composable
fun AppNavHost(onOpenClassic: () -> Unit) {
    val nav = rememberNavController()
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
        composable(Screen.Home.route) { HomeScreen(nav = nav, onOpenClassic = onOpenClassic) }
        composable(Screen.Pages.route) {
            PagesScreen(nav = nav)
        }
        composable(
            route = "page_detail/{id}",
            arguments = listOf(navArgument("id") { type = NavType.StringType }),
        ) { entry ->
            PageDetailScreen(pageId = entry.arguments?.getString("id") ?: "w1", nav = nav)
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
            PlaceholderScreen("Photos", nav, onOpenClassic, "Lands in the next build phase")
        }
        composable(Screen.System.route) {
            PlaceholderScreen("System", nav, onOpenClassic, "Lands in the next build phase")
        }
    }
}

@Composable
private fun PlaceholderScreen(
    title: String,
    nav: NavHostController,
    onOpenClassic: () -> Unit,
    note: String,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SymbolsIcon(
                "arrow_back",
                size = 20.dp,
                color = Dock.Mid,
                modifier = Modifier
                    .clickable { nav.popBackStack() }
                    .padding(end = 12.dp),
            )
            Text(title, style = DockType.headlineLg, color = Dock.Ink)
        }
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(note, style = DockType.bodySm, color = Dock.Mid)
            Spacer(Modifier.height(16.dp))
            PrimaryButton("Open classic settings") { onOpenClassic() }
        }
    }
}
