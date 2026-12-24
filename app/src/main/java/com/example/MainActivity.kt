package com.example

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.annotation.StringRes
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ui.components.AppLockGate
import com.example.ui.screens.AppPermissionsScreen
import com.example.ui.screens.OnboardingScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.TransfersScreen
import com.example.ui.screens.VaultExplorerScreen
import com.example.ui.theme.CloudedTheme
import com.example.ui.viewmodel.OnboardingViewModel
import com.example.ui.viewmodel.SettingsViewModel
import com.example.ui.viewmodel.TransfersViewModel
import com.example.ui.viewmodel.VaultExplorerViewModel
import kotlinx.serialization.Serializable

@Serializable
object TransfersRoute

@Serializable
object ExplorerRoute

@Serializable
object SettingsRoute

@Serializable
object AppPermissionsRoute

private data class NavTab(
    val route: Any,
    @StringRes val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
)

private val navTabs = listOf(
    NavTab(
        route = TransfersRoute,
        labelRes = R.string.nav_transfers,
        selectedIcon = Icons.Rounded.SwapVert,
        unselectedIcon = Icons.Outlined.SwapVert,
        testTag = "nav_tab_transfers",
    ),
    NavTab(
        route = ExplorerRoute,
        labelRes = R.string.nav_explorer,
        selectedIcon = Icons.Rounded.CloudQueue,
        unselectedIcon = Icons.Outlined.CloudQueue,
        testTag = "nav_tab_explorer",
    ),
    NavTab(
        route = SettingsRoute,
        labelRes = R.string.nav_settings,
        selectedIcon = Icons.Rounded.Settings,
        unselectedIcon = Icons.Outlined.Settings,
        testTag = "nav_tab_settings",
    ),
)

class MainActivity : FragmentActivity() {
    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val windowSizeClass = calculateWindowSizeClass(this)
            val useNavRail = windowSizeClass.widthSizeClass != WindowWidthSizeClass.Compact
            val app = application as CloudedApplication
            val settings by app.container.settingsRepository.settings.collectAsStateWithLifecycle()

            CloudedTheme {
                AppLockGate(
                    enabled = settings.appLockEnabled,
                    activity = this,
                ) {
                    if (!settings.onboardingCompleted) {
                        val onboardingVm: OnboardingViewModel = viewModel()
                        OnboardingScreen(
                            viewModel = onboardingVm,
                            onCompleted = {
                                // settings.onboardingCompleted is now true, triggering direct transition to home
                            },
                        )
                    } else {
                        CloudedAppShell(useNavRail = useNavRail)
                    }
                }
            }
        }
    }
}

@Composable
fun CloudedAppShell(useNavRail: Boolean) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    val navigateToTab: (Any) -> Unit = remember(navController) {
        { destination ->
            navController.navigate(destination) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    val isTopLevelTab = navTabs.any { currentDestination?.hasRoute(it.route::class) == true }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            if (!useNavRail && isTopLevelTab) {
                NavigationBar {
                    navTabs.forEach { tab ->
                        val selected = currentDestination?.hasRoute(tab.route::class) == true
                        val label = stringResource(tab.labelRes)
                        NavigationBarItem(
                            selected = selected,
                            onClick = { navigateToTab(tab.route) },
                            icon = {
                                Icon(
                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                    contentDescription = label,
                                )
                            },
                            label = { Text(label) },
                            modifier = Modifier.testTag(tab.testTag),
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (useNavRail && isTopLevelTab) {
                NavigationRail {
                    navTabs.forEach { tab ->
                        val selected = currentDestination?.hasRoute(tab.route::class) == true
                        val label = stringResource(tab.labelRes)
                        NavigationRailItem(
                            selected = selected,
                            onClick = { navigateToTab(tab.route) },
                            icon = {
                                Icon(
                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                    contentDescription = label,
                                )
                            },
                            label = { Text(label) },
                            modifier = Modifier.testTag(tab.testTag),
                        )
                    }
                }
            }

            NavHost(
                navController = navController,
                startDestination = TransfersRoute,
                modifier = Modifier.weight(1f),
            ) {
                composable<TransfersRoute> {
                    val vm: TransfersViewModel = viewModel()
                    TransfersScreen(
                        viewModel = vm,
                        onOpenSettings = { navigateToTab(SettingsRoute) },
                    )
                }
                composable<ExplorerRoute> {
                    val vm: VaultExplorerViewModel = viewModel()
                    VaultExplorerScreen(
                        viewModel = vm,
                        onOpenSettings = { navigateToTab(SettingsRoute) },
                    )
                }
                composable<SettingsRoute> {
                    val vm: SettingsViewModel = viewModel()
                    SettingsScreen(
                        viewModel = vm,
                        onOpenAppPermissions = {
                            navController.navigate(AppPermissionsRoute) {
                                launchSingleTop = true
                            }
                        },
                    )
                }
                composable<AppPermissionsRoute> { entry ->
                    val settingsEntry = remember(entry) {
                        navController.getBackStackEntry<SettingsRoute>()
                    }
                    val vm: SettingsViewModel = viewModel(settingsEntry)
                    AppPermissionsScreen(
                        viewModel = vm,
                        onNavigateBack = { navController.popBackStack() },
                    )
                }
            }
        }
    }
}
