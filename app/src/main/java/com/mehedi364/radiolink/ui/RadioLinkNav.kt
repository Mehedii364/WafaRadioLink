package com.mehedi364.radiolink.ui

import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.mehedi364.radiolink.data.AppState
import com.mehedi364.radiolink.ui.screens.GuardDutyScreen
import com.mehedi364.radiolink.ui.screens.HomeScreen
import com.mehedi364.radiolink.ui.screens.PrivateRoomScreen
import com.mehedi364.radiolink.ui.screens.SettingsScreen

@Composable
fun RadioLinkNav(appState: AppState) {
    val navController = rememberNavController()
    NavHost(navController = navController, startDestination = "home") {
        composable("home") {
            HomeScreen(
                appState = appState,
                onPrivateRoom = { navController.navigate("private_room") },
                onGuardDuty = { navController.navigate("guard_duty") },
                onSettings = { navController.navigate("settings") }
            )
        }
        composable("private_room") {
            PrivateRoomScreen(
                appState = appState,
                onBack = { navController.popBackStack() }
            )
        }
        composable("guard_duty") {
            GuardDutyScreen(
                appState = appState,
                onBack = { navController.popBackStack() }
            )
        }
        composable("settings") {
            SettingsScreen(
                appState = appState,
                onBack = { navController.popBackStack() }
            )
        }
    }
}
