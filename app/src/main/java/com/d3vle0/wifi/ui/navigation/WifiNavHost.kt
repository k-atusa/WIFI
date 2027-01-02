package com.d3vle0.wifi.ui.navigation

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.d3vle0.wifi.ui.screens.discovery.DiscoveryScreen
import com.d3vle0.wifi.ui.screens.session.MainSessionScreen
import com.d3vle0.wifi.ui.screens.settings.SettingsScreen
import com.d3vle0.wifi.ui.screens.welcome.WelcomeScreen

@Composable
fun WifiNavHost(
    rootState: RootAppState,
    requestedSessionTab: SessionTab?,
    onConsumedRequestedTab: () -> Unit
) {
    if (!rootState.isReady) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Box(modifier = Modifier.fillMaxSize())
        }
        return
    }

    val navController = rememberNavController()
    val startRoute: WifiRoute = remember {
        when {
            rootState.hasActiveSession -> WifiRoute.ActiveSession
            rootState.hasNickname -> WifiRoute.Discovery
            else -> WifiRoute.Welcome
        }
    }

    val backStackEntry = navController.currentBackStackEntryAsState().value
    val currentDest = backStackEntry?.destination

    // Automatically synchronize top-level screen when entering or leaving a session
    // (including when leaving from the notification's "Leave Session" action!)
    LaunchedEffect(rootState.hasActiveSession, rootState.hasNickname, currentDest) {
        val onSettings = currentDest?.hasRoute<WifiRoute.Settings>() == true
        val onActiveSession = currentDest?.hasRoute<WifiRoute.ActiveSession>() == true
        val onDiscovery = currentDest?.hasRoute<WifiRoute.Discovery>() == true

        if (rootState.hasActiveSession && !onActiveSession && !onSettings) {
            navController.navigate(WifiRoute.ActiveSession) {
                popUpTo(0) { inclusive = true }
                launchSingleTop = true
            }
        } else if (!rootState.hasActiveSession && onActiveSession) {
            val fallback = if (rootState.hasNickname) WifiRoute.Discovery else WifiRoute.Welcome
            navController.navigate(fallback) {
                popUpTo(0) { inclusive = true }
                launchSingleTop = true
            }
        } else if (rootState.hasNickname && !rootState.hasActiveSession &&
            currentDest?.hasRoute<WifiRoute.Welcome>() == true && !onDiscovery
        ) {
            navController.navigate(WifiRoute.Discovery) {
                popUpTo(0) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    NavHost(
        navController = navController,
        startDestination = startRoute,
        enterTransition = { fadeIn(animationSpec = tween(180)) },
        exitTransition = { fadeOut(animationSpec = tween(150)) },
        popEnterTransition = { fadeIn(animationSpec = tween(180)) },
        popExitTransition = { fadeOut(animationSpec = tween(150)) }
    ) {
        composable<WifiRoute.Welcome> {
            WelcomeScreen(
                onContinueToDiscovery = {
                    navController.navigate(WifiRoute.Discovery) {
                        popUpTo(WifiRoute.Welcome) { inclusive = true }
                        launchSingleTop = true
                    }
                }
            )
        }

        composable<WifiRoute.Discovery> {
            DiscoveryScreen(
                onOpenSettings = {
                    navController.navigate(WifiRoute.Settings) {
                        launchSingleTop = true
                    }
                }
            )
        }

        composable<WifiRoute.ActiveSession> {
            MainSessionScreen(
                initialTabRequest = requestedSessionTab,
                onConsumedInitialTabRequest = onConsumedRequestedTab,
                onOpenSettings = {
                    navController.navigate(WifiRoute.Settings) {
                        launchSingleTop = true
                    }
                },
                onSessionExited = {
                    navController.navigate(WifiRoute.Discovery) {
                        popUpTo(0) { inclusive = true }
                        launchSingleTop = true
                    }
                }
            )
        }

        composable<WifiRoute.Settings> { entry ->
            SettingsScreen(
                onNavigateBack = {
                    // Guard against duplicate taps during pop exit transition so the root
                    // destination underneath can never be popped into a blank screen.
                    if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                        navController.previousBackStackEntry != null
                    ) {
                        navController.popBackStack<WifiRoute.Settings>(inclusive = true)
                    }
                },
                onSessionLeft = {
                    navController.navigate(WifiRoute.Discovery) {
                        popUpTo(0) { inclusive = true }
                        launchSingleTop = true
                    }
                }
            )
        }
    }
}
