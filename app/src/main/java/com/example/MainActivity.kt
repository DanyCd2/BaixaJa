package com.example

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.service.DownloadQueueManager
import com.example.service.MetadataAnalysisManager
import com.example.ui.analyses.AnalysesScreen
import com.example.ui.analyses.AnalysesViewModel
import com.example.ui.browser.InAppBrowserScreen
import com.example.ui.history.HistoryScreen
import com.example.ui.history.HistoryViewModel
import com.example.ui.home.PasteLinkScreen
import com.example.ui.home.PasteLinkViewModel
import com.example.ui.metadata.MetadataScreen
import com.example.ui.metadata.MetadataViewModel
import com.example.ui.navigation.AnalysesRoute
import com.example.ui.navigation.BrowserRoute
import com.example.ui.navigation.HistoryRoute
import com.example.ui.navigation.HomeRoute
import com.example.ui.navigation.MetadataRoute
import com.example.ui.navigation.PlayerRoute
import com.example.ui.navigation.QueueRoute
import com.example.ui.navigation.SavedRoute
import com.example.ui.navigation.SettingsRoute
import com.example.ui.navigation.WhatsAppStatusRoute
import com.example.ui.player.PlayerScreen
import com.example.ui.queue.QueueScreen
import com.example.ui.queue.QueueViewModel
import com.example.ui.saved.SavedLinksScreen
import com.example.ui.saved.SavedLinksViewModel
import com.example.ui.settings.SettingsScreen
import com.example.ui.settings.SettingsViewModel
import com.example.ui.theme.BaixaJaTheme
import com.example.ui.whatsapp.WhatsAppStatusScreen
import com.example.ui.whatsapp.WhatsAppStatusViewModel
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val pasteLinkViewModel: PasteLinkViewModel by viewModels()

    @Inject
    lateinit var queueManager: DownloadQueueManager

    @Inject
    lateinit var analysisManager: MetadataAnalysisManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        queueManager.restorePendingDownloadsOnLaunch()
        analysisManager.recoverInterruptedOnLaunch()
        handleIncomingShareIntent(intent)

        val openSavedOnStart = intent?.getBooleanExtra(QuickSaveActivity.EXTRA_OPEN_SAVED_TAB, false) == true

        setContent {
            val themeMode by pasteLinkViewModel.themeMode.collectAsStateWithLifecycle()
            val pasteUiState by pasteLinkViewModel.uiState.collectAsStateWithLifecycle()
            val savedCount by pasteLinkViewModel.savedLinksCount.collectAsStateWithLifecycle()
            val queueCount by pasteLinkViewModel.activeQueueCount.collectAsStateWithLifecycle()
            val backgroundAnalyses by pasteLinkViewModel.backgroundAnalyses.collectAsStateWithLifecycle()
            val lifecycleOwner = LocalLifecycleOwner.current

            val notificationPermLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
            ) { }

            LaunchedEffect(Unit) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        pasteLinkViewModel.onClipboardCheckRequested()
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            BaixaJaTheme(themeMode = themeMode) {
                val navController = rememberNavController()
                val backStackEntry by navController.currentBackStackEntryAsState()
                val dest = backStackEntry?.destination

                LaunchedEffect(openSavedOnStart) {
                    if (openSavedOnStart) {
                        navController.navigate(SavedRoute) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                }

                val showBottomBar = dest?.hasRoute<MetadataRoute>() != true &&
                    dest?.hasRoute<PlayerRoute>() != true &&
                    dest?.hasRoute<WhatsAppStatusRoute>() != true &&
                    dest?.hasRoute<BrowserRoute>() != true &&
                    dest?.hasRoute<AnalysesRoute>() != true

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    contentWindowInsets = WindowInsets.safeDrawing,
                    bottomBar = {
                        if (showBottomBar) {
                            NavigationBar {
                                val homeSel = dest?.hasRoute<HomeRoute>() != false
                                NavigationBarItem(
                                    selected = homeSel,
                                    onClick = { navigateTab(navController, HomeRoute) },
                                    icon = { Icon(if (homeSel) Icons.Filled.Home else Icons.Outlined.Home, contentDescription = null) },
                                    label = { Text(stringResource(R.string.tab_home)) },
                                    modifier = Modifier.testTag("nav_home_tab"),
                                )

                                val savedSel = dest?.hasRoute<SavedRoute>() == true
                                NavigationBarItem(
                                    selected = savedSel,
                                    onClick = { navigateTab(navController, SavedRoute) },
                                    icon = {
                                        BadgedBox(
                                            badge = { if (savedCount > 0) Badge { Text("$savedCount") } },
                                        ) {
                                            Icon(if (savedSel) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder, contentDescription = null)
                                        }
                                    },
                                    label = { Text(stringResource(R.string.tab_saved)) },
                                    modifier = Modifier.testTag("nav_saved_tab"),
                                )

                                val queueSel = dest?.hasRoute<QueueRoute>() == true
                                NavigationBarItem(
                                    selected = queueSel,
                                    onClick = { navigateTab(navController, QueueRoute) },
                                    icon = {
                                        BadgedBox(
                                            badge = { if (queueCount > 0) Badge { Text("$queueCount") } },
                                        ) {
                                            Icon(if (queueSel) Icons.Filled.Download else Icons.Outlined.Download, contentDescription = null)
                                        }
                                    },
                                    label = { Text(stringResource(R.string.tab_queue)) },
                                    modifier = Modifier.testTag("nav_queue_tab"),
                                )

                                val historySel = dest?.hasRoute<HistoryRoute>() == true
                                NavigationBarItem(
                                    selected = historySel,
                                    onClick = { navigateTab(navController, HistoryRoute) },
                                    icon = { Icon(if (historySel) Icons.Filled.History else Icons.Outlined.History, contentDescription = null) },
                                    label = { Text(stringResource(R.string.tab_history)) },
                                    modifier = Modifier.testTag("nav_history_tab"),
                                )

                                val settingsSel = dest?.hasRoute<SettingsRoute>() == true
                                NavigationBarItem(
                                    selected = settingsSel,
                                    onClick = { navigateTab(navController, SettingsRoute) },
                                    icon = { Icon(if (settingsSel) Icons.Filled.Settings else Icons.Outlined.Settings, contentDescription = null) },
                                    label = { Text(stringResource(R.string.tab_settings)) },
                                    modifier = Modifier.testTag("nav_settings_tab"),
                                )
                            }
                        }
                    },
                ) { innerPadding ->
                    NavHost(
                        navController = navController,
                        startDestination = HomeRoute,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .consumeWindowInsets(innerPadding),
                    ) {
                        composable<HomeRoute> {
                            PasteLinkScreen(
                                uiState = pasteUiState,
                                themeMode = themeMode,
                                savedLinksCount = savedCount,
                                onInputChanged = pasteLinkViewModel::onInputChanged,
                                onPasteFromClipboard = pasteLinkViewModel::onPasteFromClipboardClicked,
                                onUseSuggestedClipboard = pasteLinkViewModel::onUseSuggestedClipboardLink,
                                onDismissClipboardSuggestion = pasteLinkViewModel::onDismissClipboardSuggestion,
                                onRemoveLink = pasteLinkViewModel::onRemoveLink,
                                onClearInput = pasteLinkViewModel::onClearInput,
                                onAnalyzeSingleUrl = { url ->
                                    navController.navigate(MetadataRoute(url))
                                },
                                onSaveMultipleToCollector = {
                                    pasteLinkViewModel.onSaveMultipleToCollector {
                                        navigateTab(navController, SavedRoute)
                                    }
                                },
                                onOpenSavedTab = { navigateTab(navController, SavedRoute) },
                                onToggleQuickTheme = pasteLinkViewModel::onToggleQuickTheme,
                                onUserMessageShown = pasteLinkViewModel::onUserMessageShown,
                                onApplySuggestedLinkFix = pasteLinkViewModel::onApplySuggestedLinkFix,
                                backgroundAnalyses = backgroundAnalyses,
                                onAnalyzeAllParallel = pasteLinkViewModel::onAnalyzeAllDetected,
                                onOpenAnalysisTask = { task -> navController.navigate(MetadataRoute(task.url)) },
                                onDismissAnalysisTask = pasteLinkViewModel::onDismissBackgroundAnalysis,
                                onOpenAllAnalyses = { navController.navigate(AnalysesRoute) },
                            )
                        }

                        composable<SavedRoute> {
                            val vm: SavedLinksViewModel = hiltViewModel()
                            val items by vm.savedLinks.collectAsStateWithLifecycle()
                            val selected by vm.selectedIds.collectAsStateWithLifecycle()
                            val feedback by vm.feedback.collectAsStateWithLifecycle()

                            SavedLinksScreen(
                                savedLinks = items,
                                selectedIds = selected,
                                feedback = feedback,
                                onToggleSelection = vm::toggleSelection,
                                onSelectAll = { vm.selectAll(items) },
                                onClearSelection = vm::clearSelection,
                                onAnalyzeLink = { url -> navController.navigate(MetadataRoute(url)) },
                                onDownloadItems = { list ->
                                    vm.downloadItems(list)
                                    navigateTab(navController, QueueRoute)
                                },
                                onRefreshItem = vm::refreshMetadata,
                                onRefreshAllMissing = vm::refreshAllMissing,
                                onDeleteItem = vm::deleteItem,
                                onFeedbackShown = vm::clearFeedback,
                            )
                        }

                        composable<QueueRoute> {
                            val vm: QueueViewModel = hiltViewModel()
                            val items by vm.queueItems.collectAsStateWithLifecycle()

                            QueueScreen(
                                items = items,
                                onPause = vm::pause,
                                onResume = vm::resume,
                                onCancel = vm::cancel,
                                onClearErrors = vm::clearErrors,
                            )
                        }

                        composable<HistoryRoute> {
                            val vm: HistoryViewModel = hiltViewModel()
                            val items by vm.historyItems.collectAsStateWithLifecycle()

                            HistoryScreen(
                                items = items,
                                onPlayInternal = { uri, title ->
                                    navController.navigate(PlayerRoute(uri, title))
                                },
                                onRedownload = { id ->
                                    vm.redownload(id)
                                    navigateTab(navController, QueueRoute)
                                },
                                onDelete = vm::delete,
                            )
                        }

                        composable<SettingsRoute> {
                            val vm: SettingsViewModel = hiltViewModel()
                            val prefs by vm.preferences.collectAsStateWithLifecycle()
                            val usage by vm.dataUsage.collectAsStateWithLifecycle()
                            val engine by vm.engineState.collectAsStateWithLifecycle()
                            val updating by vm.isUpdatingEngine.collectAsStateWithLifecycle()
                            val feedback by vm.feedback.collectAsStateWithLifecycle()

                            SettingsScreen(
                                preferences = prefs,
                                dataUsage = usage,
                                engineState = engine,
                                isUpdatingEngine = updating,
                                feedback = feedback,
                                onOpenWhatsAppStatus = { navController.navigate(WhatsAppStatusRoute) },
                                onOpenBrowser = { navController.navigate(BrowserRoute) },
                                onSetThemeMode = vm::setThemeMode,
                                onSetWifiOnly = vm::setWifiOnly,
                                onSetRememberQuality = vm::setRememberQualityChoice,
                                onSetDefaultQuality = vm::setDefaultQualityMode,
                                onSetMaxConcurrentDownloads = vm::setMaxConcurrentDownloads,
                                onSetConcurrentFragments = vm::setConcurrentFragments,
                                onSetDestinationMode = vm::setDownloadDestinationMode,
                                onSetCustomFolder = vm::setCustomDownloadFolder,
                                onSetUseRemoteServer = vm::setUseRemoteServer,
                                onSetRemoteServerMode = vm::setRemoteServerMode,
                                onSaveAndTestRemoteServer = vm::saveAndTestRemoteServer,
                                onUpdateEngineClicked = vm::updateYoutubeDlNow,
                                onRefreshStorage = vm::refreshStorage,
                                onMessageShown = vm::clearMessage,
                            )
                        }

                        composable<MetadataRoute> { entry ->
                            val route = entry.toRoute<MetadataRoute>()
                            val vm: MetadataViewModel = hiltViewModel()
                            val state by vm.uiState.collectAsStateWithLifecycle()

                            MetadataScreen(
                                url = route.url,
                                uiState = state,
                                onLoad = vm::load,
                                onBack = { navController.popBackStack() },
                                onCancelAnalysis = {
                                    vm.cancelActiveAnalysis()
                                    navController.popBackStack()
                                },
                                onOpenQualitySheet = vm::onOpenQualitySheet,
                                onDismissQualitySheet = vm::onDismissQualitySheet,
                                onRememberChoiceChanged = vm::onRememberChoiceChanged,
                                onDestinationModeSelected = vm::onDestinationModeSelected,
                                onCustomFolderSelected = vm::onCustomFolderSelected,
                                onFormatChosen = vm::onFormatChosen,
                                onTogglePlaylistEntry = vm::onTogglePlaylistEntry,
                                onSelectAllPlaylist = vm::onSelectAllPlaylist,
                                onDismissPendingCheck = vm::onDismissPendingCheck,
                                onConfirmDownload = vm::confirmDownload,
                                onNavigateToQueue = {
                                    vm.onNavigatedToQueue()
                                    navController.popBackStack()
                                    navigateTab(navController, QueueRoute)
                                },
                            )
                        }

                        composable<PlayerRoute> { entry ->
                            val route = entry.toRoute<PlayerRoute>()
                            PlayerScreen(
                                mediaUriString = route.mediaUri,
                                title = route.title,
                                onBack = { navController.popBackStack() },
                            )
                        }

                        composable<WhatsAppStatusRoute> {
                            val vm: WhatsAppStatusViewModel = hiltViewModel()
                            val state by vm.uiState.collectAsStateWithLifecycle()

                            WhatsAppStatusScreen(
                                uiState = state,
                                onFolderPicked = vm::onFolderPicked,
                                onReload = vm::reload,
                                onSaveStatus = vm::saveToGallery,
                                onPlayVideo = { uri, title ->
                                    navController.navigate(PlayerRoute(uri, title))
                                },
                                onMessageShown = vm::clearMessage,
                                onBack = { navController.popBackStack() },
                            )
                        }

                        composable<BrowserRoute> {
                            val vm: SettingsViewModel = hiltViewModel()
                            InAppBrowserScreen(
                                cookieStoreHelper = vm.cookieStoreHelper,
                                onAnalyzeUrl = { url -> navController.navigate(MetadataRoute(url)) },
                                onBack = { navController.popBackStack() },
                            )
                        }

                        composable<AnalysesRoute> {
                            val vm: AnalysesViewModel = hiltViewModel()
                            val analyses by vm.analyses.collectAsStateWithLifecycle()

                            AnalysesScreen(
                                analyses = analyses,
                                onBack = { navController.popBackStack() },
                                onOpenTask = { task -> navController.navigate(MetadataRoute(task.url)) },
                                onAnalyzeUrl = vm::analyzeUrl,
                                onPauseTask = vm::pause,
                                onRetryTask = vm::retry,
                                onResumeAllStopped = vm::resumeAllStopped,
                                onRemoveTask = vm::remove,
                                onClearErrors = vm::clearErrors,
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShareIntent(intent)
    }

    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
            pasteLinkViewModel.onSharedTextReceived(sharedText)
        }
    }

    private fun <T : Any> navigateTab(navController: androidx.navigation.NavHostController, route: T) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }
}
