package eu.animaengine.android.ui

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
    const val FLOATING = "floating"
    const val LICENCES = "licences"
}

/** The screen the app opens on. */
enum class StartScreen(internal val route: String) {
    HOME(Routes.HOME),
    WALLPAPER(Routes.WALLPAPER),
    FLOATING(Routes.FLOATING),
}

/**
 * The app's screens, from home — or, opened by the wallpaper picker's
 * settings button or the floating characters' notification, from that
 * screen, where going back leaves ([onExit]).
 *
 * A file another app handed in ([received]) opens the scenes screen over
 * home, which takes it in and says what it held.
 */
@Composable
fun AnimaNavHost(
    start: StartScreen = StartScreen.HOME,
    received: Uri? = null,
    onReceivedTaken: () -> Unit = {},
    onExit: () -> Unit = {},
) {
    val nav = rememberNavController()
    val back: () -> Unit = { if (!nav.popBackStack()) onExit() }
    NavHost(navController = nav, startDestination = start.route) {
        composable(Routes.HOME) {
            HomeScreen(
                viewModel = viewModel(),
                onEdit = { nav.navigate(Routes.EDITOR) },
                onScenes = { nav.navigate(Routes.SCENES) },
                onLibrary = { nav.navigate(Routes.LIBRARY) },
                onWallpaper = { nav.navigate(Routes.WALLPAPER) },
                onFloating = { nav.navigate(Routes.FLOATING) },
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
                onBack = back,
                onOpened = { if (!nav.popBackStack()) nav.navigate(Routes.HOME) },
                received = received,
                onReceivedTaken = onReceivedTaken,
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
            SettingsScreen(
                viewModel = viewModel(),
                onBack = { nav.popBackStack() },
                onLicences = { nav.navigate(Routes.LICENCES) },
            )
        }
        composable(Routes.WALLPAPER) {
            WallpaperScreen(viewModel = viewModel(), onBack = back)
        }
        composable(Routes.FLOATING) {
            FloatingScreen(viewModel = viewModel(), onBack = back)
        }
        composable(Routes.LICENCES) {
            LicencesScreen(viewModel = viewModel(), onBack = { nav.popBackStack() })
        }
    }
    // After the NavHost, which has its graph by then.
    LaunchedEffect(received) {
        if (received != null && nav.currentDestination?.route != Routes.SCENES) {
            nav.navigate(Routes.SCENES) { launchSingleTop = true }
        }
    }
}
