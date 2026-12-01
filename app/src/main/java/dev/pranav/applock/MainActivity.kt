package dev.pranav.applock

import dev.pranav.applock.core.utils.appLockRepository
import dev.pranav.applock.core.utils.hasUsagePermission
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.compose.rememberNavController
import dev.pranav.applock.core.navigation.AppNavHost
import dev.pranav.applock.core.navigation.NavigationManager
import dev.pranav.applock.core.navigation.Screen
import dev.pranav.applock.ui.theme.AppLockTheme

class MainActivity : FragmentActivity() {

    private lateinit var navigationManager: NavigationManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        navigationManager = NavigationManager(this)

        setContent {
            AppLockTheme {
                val navController = rememberNavController()
                val startDestination = navigationManager.determineStartDestination()

                AppNavHost(
                    navController = navController,
                    startDestination = startDestination
                )

                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    handleOnResume(navController)
                }
            }
        }
    }

    private fun handleOnResume(navController: androidx.navigation.NavHostController) {
        val currentRoute = navController.currentDestination?.route

        if (navigationManager.shouldSkipPasswordCheck(currentRoute)) {
            return
        }

        if (currentRoute != Screen.PasswordOverlay.route && currentRoute != Screen.SetPassword.route && currentRoute != Screen.SetPasswordPattern.route && currentRoute != Screen.SetPasswordAlphanumeric.route) {
            navController.navigate(Screen.PasswordOverlay.route)
        }
    }

    override fun onResume() {
        super.onResume()
        // Make sure the Accessibility service isn't left on when it's not needed
        dev.pranav.applock.services.AppLockAccessibilityService.disableIfUnused()
        ensureLockServiceRunning()
    }

    /**
     * Usage Stats mode: (re)start the background lock service if it isn't running,
     * e.g. after a force stop or after Android killed it. Without this nothing gets locked.
     */
    private fun ensureLockServiceRunning() {
        try {
            val repo = appLockRepository()
            if (repo.getBackendImplementation() == dev.pranav.applock.data.repository.BackendImplementation.USAGE_STATS &&
                hasUsagePermission() &&
                !dev.pranav.applock.services.UsageLockService.isServiceRunning
            ) {
                androidx.core.content.ContextCompat.startForegroundService(
                    this,
                    android.content.Intent(this, dev.pranav.applock.services.UsageLockService::class.java)
                )
            }
        } catch (e: Exception) {
            android.util.Log.e("MainActivity", "Couldn't start lock service", e)
        }
    }
}


