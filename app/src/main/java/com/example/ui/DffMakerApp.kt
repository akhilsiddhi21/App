package com.example.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.example.ui.components.ServerSettingsDialog
import com.example.ui.navigation.ExportsRoute
import com.example.ui.navigation.PipelineRoute
import com.example.ui.navigation.StudioRoute
import com.example.ui.screens.ExportsScreen
import com.example.ui.screens.ModStudioScreen
import com.example.ui.screens.PipelineScreen
import com.example.ui.viewmodel.DffMakerViewModel

private data class NavItem(
    val route: Any,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val NAV_ITEMS = listOf(
    NavItem(
        route = StudioRoute,
        labelRes = R.string.nav_studio,
        selectedIcon = Icons.Rounded.DirectionsCar,
        unselectedIcon = Icons.Outlined.DirectionsCar,
        testTag = "nav_studio"
    ),
    NavItem(
        route = PipelineRoute,
        labelRes = R.string.nav_pipeline,
        selectedIcon = Icons.Rounded.AccountTree,
        unselectedIcon = Icons.Outlined.AccountTree,
        testTag = "nav_pipeline"
    ),
    NavItem(
        route = ExportsRoute,
        labelRes = R.string.nav_exports,
        selectedIcon = Icons.Rounded.FolderZip,
        unselectedIcon = Icons.Outlined.FolderZip,
        testTag = "nav_exports"
    )
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DffMakerApp(viewModel: DffMakerViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = backStackEntry?.destination
    var showServerDialog by remember { mutableStateOf(false) }

    val navigateTo: (Any) -> Unit = { target ->
        navController.navigate(target) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleLarge
                        )
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                viewModel.testServerConnection()
                                showServerDialog = true
                            },
                            modifier = Modifier.testTag("topbar_server_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Dns,
                                contentDescription = stringResource(R.string.server_settings_title)
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar {
                        NAV_ITEMS.forEach { item ->
                            val selected = currentDest?.hasRoute(item.route::class) == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTo(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = stringResource(item.labelRes)
                                    )
                                },
                                label = { Text(stringResource(item.labelRes)) },
                                modifier = Modifier.testTag(item.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail {
                        NAV_ITEMS.forEach { item ->
                            val selected = currentDest?.hasRoute(item.route::class) == true
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTo(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = stringResource(item.labelRes)
                                    )
                                },
                                label = { Text(stringResource(item.labelRes)) },
                                modifier = Modifier.testTag(item.testTag)
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = StudioRoute,
                    modifier = Modifier.weight(1f)
                ) {
                    composable<StudioRoute> {
                        ModStudioScreen(
                            uiState = uiState,
                            onPickImage = viewModel::selectImage,
                            onPickFrontImage = viewModel::selectFrontImage,
                            onPickRearImage = viewModel::selectRearImage,
                            onSelectAngleHint = viewModel::selectPhotoAngleHint,
                            onSelectLengthScale = viewModel::selectVehicleLengthScale,
                            onModelNameChange = viewModel::updateModelName,
                            onSelectCompression = viewModel::selectTextureCompression,
                            onOpenServerSettings = {
                                viewModel.testServerConnection()
                                showServerDialog = true
                            },
                            onToggleTheme = viewModel::toggleDarkTheme,
                            onGenerateClick = {
                                viewModel.startGeneration { navigateTo(PipelineRoute) }
                            },
                            onDismissError = viewModel::dismissError
                        )
                    }
                    composable<PipelineRoute> {
                        PipelineScreen(
                            uiState = uiState,
                            onDownloadAndSave = viewModel::downloadAndSaveToDownloads,
                            onSharePair = { viewModel.shareGeneratedPair(context) },
                            onBackToStudio = { navigateTo(StudioRoute) }
                        )
                    }
                    composable<ExportsRoute> {
                        ExportsScreen(
                            exports = uiState.exportHistory,
                            onDeleteRecord = viewModel::deleteHistoryItem
                        )
                    }
                }
            }
        }
    }

    if (showServerDialog) {
        ServerSettingsDialog(
            generationMode = uiState.generationMode,
            currentUrl = uiState.serverUrl,
            healthState = uiState.healthState,
            onSelectMode = viewModel::selectGenerationMode,
            onSaveAndTest = viewModel::updateAndTestServerUrl,
            onDismiss = { showServerDialog = false }
        )
    }
}
