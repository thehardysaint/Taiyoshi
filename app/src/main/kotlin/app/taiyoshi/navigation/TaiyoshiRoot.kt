package app.taiyoshi.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.runtime.LaunchedEffect
import app.taiyoshi.di.AppContainer
import app.taiyoshi.feature.creator.CreatorScreen
import app.taiyoshi.feature.creator.CreatorViewModel
import app.taiyoshi.feature.explore.ExploreScreen
import app.taiyoshi.feature.explore.ExploreViewModel
import app.taiyoshi.feature.home.HomeScreen
import app.taiyoshi.feature.home.HomeViewModel
import app.taiyoshi.feature.installed.InstalledScreen
import app.taiyoshi.feature.installed.InstalledViewModel
import app.taiyoshi.feature.repositories.RepositoriesScreen
import app.taiyoshi.feature.repositories.RepositoriesViewModel
import app.taiyoshi.feature.settings.SettingsScreen
import app.taiyoshi.feature.settings.SettingsViewModel
import app.taiyoshi.feature.updates.UpdateCenterScreen
import app.taiyoshi.feature.updates.UpdateCenterViewModel

/**
 * App shell: bottom navigation across the five primary destinations,
 * plus the secondary Repositories route.
 */
@Composable
fun TaiyoshiRoot(
    container: AppContainer,
    initialUpdateCenter: Boolean = false,
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    // Notification deep-link: open the Update Center on first composition.
    if (initialUpdateCenter) {
        LaunchedEffect(Unit) {
            navController.navigate(Routes.UPDATE_CENTER)
        }
    }
    val primaryRoutes = Destination.entries.map { it.route }
    val showBottomBar = currentRoute == null || currentRoute in primaryRoutes ||
        currentRoute == Routes.REPOSITORIES

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    Destination.entries.forEach { destination ->
                        NavigationBarItem(
                            selected = currentRoute == destination.route,
                            onClick = {
                                navController.navigate(destination.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(destination.icon, contentDescription = destination.label) },
                            label = { Text(destination.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = Destination.HOME.route,
            modifier = Modifier.padding(padding),
        ) {
            composable(Destination.HOME.route) {
                val vm: HomeViewModel = viewModel(
                    factory = HomeViewModel.factory(
                        discovery = container.discovery,
                        store = container.repositoryStore,
                        planner = container.updatePlanner,
                        manager = container.repositoryManager,
                    ),
                )
                HomeScreen(
                    viewModel = vm,
                    onOpenRepositories = { navController.navigate(Routes.REPOSITORIES) },
                    onOpenExplore = { navController.navigate(Destination.EXPLORE.route) },
                    onOpenInstalled = { navController.navigate(Destination.INSTALLED.route) },
                    onOpenUpdateCenter = { navController.navigate(Routes.UPDATE_CENTER) },
                )
            }

            composable(Destination.EXPLORE.route) {
                val vm: ExploreViewModel = viewModel(
                    factory = ExploreViewModel.factory(
                        store = container.repositoryStore,
                        registry = container.compatibilityRegistry,
                        discovery = container.discovery,
                        readerSelection = container.readerSelection,
                    ),
                )
                ExploreScreen(viewModel = vm)
            }

            composable(Destination.INSTALLED.route) {
                val vm: InstalledViewModel = viewModel(
                    factory = InstalledViewModel.factory(
                        discovery = container.discovery,
                        store = container.repositoryStore,
                        planner = container.updatePlanner,
                        coordinator = container.downloadCoordinator,
                        manager = container.repositoryManager,
                        readerSelection = container.readerSelection,
                    ),
                )
                InstalledScreen(
                    viewModel = vm,
                    onOpenUpdateCenter = { navController.navigate(Routes.UPDATE_CENTER) },
                )
            }

            composable(Destination.CREATOR.route) {
                val vm: CreatorViewModel = viewModel(
                    factory = CreatorViewModel.factory(
                        storage = container.projectStorage,
                        tester = container.sourceTestClient,
                        buildProvider = container.buildProvider,
                        buildEndpoint = container.buildEndpoint,
                        preferences = container.preferences,
                        exportDir = container.creatorExportDir,
                    ),
                )
                CreatorScreen(viewModel = vm)
            }

            composable(Destination.SETTINGS.route) {
                val vm: SettingsViewModel = viewModel(
                    factory = SettingsViewModel.factory(
                        preferences = container.preferences,
                        scheduler = container.backgroundScheduler,
                        updateCheckScheduler = container.updateCheckScheduler,
                    ),
                )
                SettingsScreen(
                    viewModel = vm,
                    onOpenRepositories = { navController.navigate(Routes.REPOSITORIES) },
                )
            }

            composable(Routes.UPDATE_CENTER) {
                val vm: UpdateCenterViewModel = viewModel(
                    factory = UpdateCenterViewModel.factory(
                        store = container.repositoryStore,
                        discovery = container.discovery,
                        planner = container.updatePlanner,
                        registry = container.compatibilityRegistry,
                        readerSelection = container.readerSelection,
                        queue = container.downloadQueue,
                        coordinator = container.downloadCoordinator,
                        pipeline = container.updatePipeline,
                        history = container.updateHistoryStore,
                    ),
                )
                UpdateCenterScreen(
                    viewModel = vm,
                    onBack = { navController.popBackStack() },
                )
            }

            composable(Routes.REPOSITORIES) {
                val vm: RepositoriesViewModel = viewModel(
                    factory = RepositoriesViewModel.factory(
                        store = container.repositoryStore,
                        manager = container.repositoryManager,
                    ),
                )
                RepositoriesScreen(
                    viewModel = vm,
                    onBack = { navController.popBackStack() },
                )
            }
        }
    }
}
