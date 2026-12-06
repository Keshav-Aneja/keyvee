package com.keyvee.pianocoach.ui.navigation

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.keyvee.pianocoach.BuildConfig
import com.keyvee.pianocoach.data.AppSettings
import com.keyvee.pianocoach.di.AppContainer
import com.keyvee.pianocoach.di.LocalAppContainer
import com.keyvee.pianocoach.ui.importflow.ImportScreen
import com.keyvee.pianocoach.ui.lab.LabScreen
import com.keyvee.pianocoach.ui.library.LibraryScreen
import com.keyvee.pianocoach.ui.permission.MicrophonePermissionGate
import com.keyvee.pianocoach.ui.practice.PracticeScreen
import com.keyvee.pianocoach.ui.settings.SettingsScreen

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppNavHost(container: AppContainer) {
    val navController = rememberNavController()
    val settings by container.settingsRepository.settings.collectAsStateWithLifecycle(
        initialValue = AppSettings()
    )
    val labVisible = BuildConfig.DEBUG || settings.labModeEnabled

    CompositionLocalProvider(LocalAppContainer provides container) {
        NavHost(
            navController = navController,
            startDestination = Routes.LIBRARY,
            modifier = Modifier.fillMaxSize()
        ) {
            composable(Routes.LIBRARY) {
                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = { Text("Piano Coach") },
                            actions = {
                                IconButton(
                                    onClick = { navController.navigate(Routes.SETTINGS) }
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Settings,
                                        contentDescription = "Settings"
                                    )
                                }
                                if (labVisible) {
                                    IconButton(
                                        onClick = { navController.navigate(Routes.LAB) }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Build,
                                            contentDescription = "Lab"
                                        )
                                    }
                                }
                            }
                        )
                    }
                ) { padding ->
                    Box(modifier = Modifier.padding(padding)) {
                        LibraryScreen(
                            onImport = { navController.navigate(Routes.IMPORT) },
                            onOpenSong = { songId ->
                                navController.navigate(Routes.practice(songId))
                            }
                        )
                    }
                }
            }

            composable(Routes.IMPORT) {
                ImportScreen(
                    onImported = { songId ->
                        navController.navigate(Routes.practice(songId)) {
                            popUpTo(Routes.IMPORT) { inclusive = true }
                        }
                    },
                    onCancel = { navController.popBackStack() }
                )
            }

            composable(
                route = Routes.PRACTICE,
                arguments = listOf(
                    navArgument(Routes.PRACTICE_ARG_SONG_ID) {
                        type = NavType.StringType
                    }
                )
            ) { backStackEntry ->
                val songId = backStackEntry.arguments
                    ?.getString(Routes.PRACTICE_ARG_SONG_ID)
                    .orEmpty()

                PracticeLandscapeRoute {
                    MicrophonePermissionGate(
                        onExit = { navController.popBackStack() }
                    ) {
                        PracticeScreen(
                            songId = songId,
                            onExit = { navController.popBackStack() },
                            onSettings = { navController.navigate(Routes.SETTINGS) }
                        )
                    }
                }
            }

            composable(Routes.SETTINGS) {
                SettingsScreen(onBack = { navController.popBackStack() })
            }

            composable(Routes.LAB) {
                LabScreen(onBack = { navController.popBackStack() })
            }
        }
    }
}

@Composable
private fun PracticeLandscapeRoute(content: @Composable () -> Unit) {
    val activity = LocalContext.current.findActivity()
    DisposableEffect(activity) {
        val previousOrientation = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            if (previousOrientation != null) {
                activity.requestedOrientation = previousOrientation
            }
        }
    }
    content()
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
