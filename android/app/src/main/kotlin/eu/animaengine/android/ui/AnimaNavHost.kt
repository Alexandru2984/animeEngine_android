package eu.animaengine.android.ui

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController

/** The app's screens. */
private object Routes {
    const val HOME = "home"
    const val EDITOR = "editor"
    const val SCENES = "scenes"
    const val LIBRARY = "library"
    const val SETTINGS = "settings"
    const val WALLPAPER = "wallpaper"
}

/**
 * The app's screens, from home — or, opened by the wallpaper picker's
 * settings button, from the wallpaper's, where going back leaves ([onExit]).
 */
@Composable
fun AnimaNavHost(openWallpaper: Boolean = false, onExit: () -> Unit = {}) {
    val nav = rememberNavController()
    val back: () -> Unit = { if (!nav.popBackStack()) onExit() }
    NavHost(navController = nav, startDestination = if (openWallpaper) Routes.WALLPAPER else Routes.HOME) {
        composable(Routes.HOME) {
            HomeScreen(
                viewModel = viewModel(),
                onEdit = { nav.navigate(Routes.EDITOR) },
                onScenes = { nav.navigate(Routes.SCENES) },
                onLibrary = { nav.navigate(Routes.LIBRARY) },
                onWallpaper = { nav.navigate(Routes.WALLPAPER) },
                onSettings = { nav.navigate(Routes.SETTINGS) },
            )
        }
        composable(Routes.EDITOR) {
            EditorScreen(
                viewModel = viewModel(),
                onBack = { nav.popBackStack() },
                onAddCharacter = { nav.navigate(Routes.LIBRARY) },
            )
        }
        composable(Routes.SCENES) {
            ScenesScreen(
                viewModel = viewModel(),
                onBack = { nav.popBackStack() },
                onOpened = { nav.popBackStack() },
            )
        }
        composable(Routes.LIBRARY) {
            LibraryScreen(
                viewModel = viewModel(),
                onBack = { nav.popBackStack() },
                // From the editor, back to it to place the character; from home, stay.
                onAdded = {
                    if (nav.previousBackStackEntry?.destination?.route == Routes.EDITOR) nav.popBackStack()
                },
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(viewModel = viewModel(), onBack = { nav.popBackStack() })
        }
        composable(Routes.WALLPAPER) {
            WallpaperScreen(viewModel = viewModel(), onBack = back)
        }
    }
}
