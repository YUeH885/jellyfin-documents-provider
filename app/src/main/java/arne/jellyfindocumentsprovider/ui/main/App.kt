package arne.jellyfindocumentsprovider.ui.main

import android.content.Intent
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.work.WorkManager
import arne.jellyfindocumentsprovider.ServerWizardActivity
import arne.jellyfindocumentsprovider.common.EventCategory
import arne.jellyfindocumentsprovider.common.InMemoryLogBuffer
import arne.jellyfindocumentsprovider.common.StatusEventManager
import arne.jellyfindocumentsprovider.common.preferences
import arne.jellyfindocumentsprovider.ui.components.StatusChips
import arne.jellyfindocumentsprovider.ui.components.StatusDetailDialog
import arne.jellyfindocumentsprovider.vfs.LibrarySync
import logcat.LogPriority

private const val LOG_LEVEL = "LOG_LEVEL"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(snackbarHostState: SnackbarHostState, onServerClick: (Long) -> Unit) {
    val navController = rememberNavController()
    val context = LocalContext.current
    val workManager = remember { WorkManager.getInstance(context) }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    val events by StatusEventManager.events.collectAsStateWithLifecycle()
    val syncing = events.any { it.category == EventCategory.SYNC }
    var detailCategory by remember { mutableStateOf<EventCategory?>(null) }
    val prefs = remember { context.preferences }
    var logFilterLevel by remember {
        val savedName = prefs.getString(LOG_LEVEL, null)
        mutableStateOf(LogPriority.entries.find { it.name == savedName } ?: LogPriority.INFO)
    }
    var showLogFilterMenu by remember { mutableStateOf(false) }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
                title = { Text(currentRoute ?: AppRoute.Home.name) },
                actions = {
                    StatusChips(events = events, onCategoryClick = { detailCategory = it })
                    if (currentRoute == AppRoute.Logs.name) {
                        Box {
                            AssistChip(
                                onClick = { showLogFilterMenu = true },
                                label = { Text(logFilterLevel.name, fontSize = 11.sp) },
                            )
                            DropdownMenu(
                                expanded = showLogFilterMenu,
                                onDismissRequest = { showLogFilterMenu = false }
                            ) {
                                LogPriority.entries.forEach { level ->
                                    DropdownMenuItem(
                                        text = { Text(level.name) },
                                        onClick = {
                                            logFilterLevel = level
                                            prefs.edit().putString(LOG_LEVEL, level.name).apply()
                                            showLogFilterMenu = false
                                        }
                                    )
                                }
                            }
                        }
                        IconButton(onClick = { InMemoryLogBuffer.clear() }) {
                            Icon(Icons.Filled.Clear, contentDescription = "Clear logs")
                        }
                    }
                    if (currentRoute == AppRoute.Home.name) {
                        IconButton(enabled = !syncing, onClick = { LibrarySync.refreshNow(workManager) }) {
                            Icon(Icons.Filled.Sync, contentDescription = "Sync")
                        }
                        IconButton(onClick = {
                            context.startActivity(Intent(context, ServerWizardActivity::class.java))
                        }) {
                            Icon(Icons.Filled.Add, contentDescription = "Add Server")
                        }
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                AppRoute.entries.forEach { route ->
                    val selected = route.name == currentRoute
                    NavigationBarItem(
                        selected = selected,
                        icon = { Icon(if (selected) route.selectedIcon else route.icon, contentDescription = null) },
                        label = { Text(route.name) },
                        onClick = {
                            if (!selected) {
                                navController.navigate(route.name) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            }
                        }
                    )
                }
            }
        }
    ) { innerPadding ->
        Column(modifier = Modifier.padding(innerPadding)) {
            if (syncing) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            NavHost(
                navController = navController,
                startDestination = AppRoute.Home.name,
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(),
                enterTransition = {
                    val direction = routeDirection(initialState.destination.route, targetState.destination.route)
                    slideInHorizontally(
                        initialOffsetX = { direction * it },
                        animationSpec = tween(durationMillis = 300)
                    )
                },
                exitTransition = {
                    val direction = routeDirection(initialState.destination.route, targetState.destination.route)
                    slideOutHorizontally(
                        targetOffsetX = { -direction * it },
                        animationSpec = tween(durationMillis = 300)
                    )
                },
            ) {
                composable(AppRoute.Home.name) { HomeScreen(syncing, onServerClick) }
                composable(AppRoute.Cache.name) { CacheScreen() }
                composable(AppRoute.Logs.name) { LogScreen(logFilterLevel) }
                composable(AppRoute.Settings.name) { SettingScreen() }
            }
        }

        detailCategory?.let { category ->
            StatusDetailDialog(
                category = category,
                events = events.filter { it.category == category },
                onDismiss = { detailCategory = null },
            )
        }
    }
}

private fun routeDirection(from: String?, to: String?): Int {
    val fromIndex = AppRoute.entries.indexOfFirst { it.name == from }
    val toIndex = AppRoute.entries.indexOfFirst { it.name == to }
    return if (toIndex >= fromIndex) 1 else -1
}

private enum class AppRoute(
    val icon: ImageVector,
    val selectedIcon: ImageVector,
) {
    Home(Icons.Outlined.Home, Icons.Filled.Home),
    Cache(Icons.Outlined.Inbox, Icons.Filled.Inbox),
    Logs(Icons.AutoMirrored.Outlined.FormatListBulleted, Icons.AutoMirrored.Filled.FormatListBulleted),
    Settings(Icons.Outlined.Settings, Icons.Filled.Settings),
}
