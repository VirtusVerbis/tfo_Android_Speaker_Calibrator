package com.tfs.speakercalib.ui

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController

object Routes {
    const val MAIN = "main"
    const val PROFILE_DETAILS = "profile_details"
}

@Composable
fun TfsNavHost() {
    val navController = rememberNavController()
    val viewModel: MainViewModel = viewModel()
    NavHost(navController = navController, startDestination = Routes.MAIN) {
        composable(Routes.MAIN) {
            MainScreen(
                viewModel = viewModel,
                onViewProfile = {
                    navController.navigate(Routes.PROFILE_DETAILS)
                },
            )
        }
        composable(Routes.PROFILE_DETAILS) {
            ProfileDetailsScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() },
            )
        }
    }
}