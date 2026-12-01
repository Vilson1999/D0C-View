package com.example

import android.Manifest
import android.app.Activity
import android.content.ContentResolver
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.model.ScreenOrientationPolicy
import com.example.model.ThemeMode
import com.example.ui.screens.AppOpenLoadingScreen
import com.example.ui.screens.DocumentViewerScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.AppMotionPolicy
import com.example.ui.theme.DocVaultTheme
import com.example.viewmodel.MainViewModel

private const val ROUTE_HOME = "home"
private const val ROUTE_EXTERNAL_LOADING = "external_loading"
private const val ROUTE_VIEWER = "viewer/{docId}"
private const val ROUTE_SETTINGS = "settings"

internal fun encodeNavDocId(docId: String): String =
    java.util.Base64.getUrlEncoder().withoutPadding()
        .encodeToString(docId.toByteArray(Charsets.UTF_8))

internal fun decodeNavDocId(encodedDocId: String): String {
    if (encodedDocId.isBlank()) return ""
    return runCatching {
        String(java.util.Base64.getUrlDecoder().decode(encodedDocId), Charsets.UTF_8)
    }.getOrElse { Uri.decode(encodedDocId) }
}

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            splashScreen.setOnExitAnimationListener { splashScreenView ->
                splashScreenView.remove()
            }
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        )
        val launchedExternalView = extractIncomingViewUri(intent) != null
        handleIncomingIntent(intent)

        setContent {
            DocVaultApp(
                viewModel = viewModel,
                startedFromExternalOpen = launchedExternalView
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun extractIncomingViewUri(intent: Intent?): Uri? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_VIEW -> {
                intent.data ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            }
            Intent.ACTION_SEND -> {
                val streamUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
                }
                streamUri ?: intent.data ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            }
            else -> null
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val uri = extractIncomingViewUri(intent) ?: return
        viewModel.handleIncomingViewUri(uri, intent?.type)
    }
}

@Composable
private fun DocVaultApp(
    viewModel: MainViewModel,
    startedFromExternalOpen: Boolean = false
) {
    val uiState by viewModel.homeUiState.collectAsStateWithLifecycle()
    val externalRequest by viewModel.openExternalDoc.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val navController = rememberNavController()
    val currentBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = currentBackStackEntry?.destination?.route
    val snackbarHostState = remember { SnackbarHostState() }
    var showAppOpenLoading by rememberSaveable { mutableStateOf(!startedFromExternalOpen) }
    var closeAppOnViewerBack by rememberSaveable { mutableStateOf(startedFromExternalOpen) }

    val systemDark = isSystemInDarkTheme()
    val isDarkTheme = when (uiState.settings.themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val activity = context as? Activity
    // Refresh and scan only if storage permission changed after returning from system settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onForegroundResume()
                if (activity != null && ScreenOrientationPolicy.isSystemAutoRotateEnabled(context.contentResolver)) {
                    // When returning from background with system auto-rotate active, keep sensor control unlocked
                    if (navController.currentBackStackEntry?.destination?.route != ROUTE_VIEWER) {
                        activity.requestedOrientation = ScreenOrientationPolicy.resolveSensorFollowOrientation()
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(context, activity) {
        val contentObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                if (activity != null && ScreenOrientationPolicy.isSystemAutoRotateEnabled(context.contentResolver)) {
                    activity.requestedOrientation = ScreenOrientationPolicy.resolveSensorFollowOrientation()
                }
            }
        }
        runCatching {
            context.contentResolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION),
                false,
                contentObserver
            )
        }
        onDispose {
            runCatching { context.contentResolver.unregisterContentObserver(contentObserver) }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { msg ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.externalOpenFailed.collect {
            if (navController.currentBackStackEntry?.destination?.route == ROUTE_EXTERNAL_LOADING) {
                Toast.makeText(context, "Unable to open this document", Toast.LENGTH_SHORT).show()
                activity?.finish()
            }
        }
    }

    // Navigate directly if an external VIEW intent opened a file (even if its Home pill is hidden)
    LaunchedEffect(externalRequest) {
        val request = externalRequest ?: return@LaunchedEffect
        val doc = request.document
        showAppOpenLoading = false
        closeAppOnViewerBack = request.closeAppOnBack
        viewModel.recordDocumentOpened(doc)
        val encodedId = encodeNavDocId(doc.id)
        viewModel.consumeExternalDocNavigation(doc)
        navController.navigate("viewer/$encodedId") {
            if (request.closeAppOnBack) {
                popUpTo(navController.graph.id) { inclusive = true }
            }
            launchSingleTop = true
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            takePersistableReadOrWritePermission(context.contentResolver, uri)
            viewModel.onSafFolderPicked(uri)
        }
    }

    val fileImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            takePersistableReadOrWritePermission(context.contentResolver, uri)
            viewModel.onImportedFilePicked(uri)
        }
    }

    val legacyPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshStorageAccessAndScan(userInitiated = true)
    }

    val manageAllFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refreshStorageAccessAndScan(userInitiated = true)
    }

    val requestStorageAccess: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val packageIntent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
            val fallbackIntent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            runCatching {
                manageAllFilesLauncher.launch(packageIntent)
            }.onFailure {
                runCatching {
                    manageAllFilesLauncher.launch(fallbackIntent)
                }.onFailure {
                    folderPickerLauncher.launch(null)
                }
            }
        } else {
            legacyPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                )
            )
        }
    }

    LaunchedEffect(Unit) {
        viewModel.writePermissionRequired.collect {
            requestStorageAccess()
        }
    }

    val openImportFile: () -> Unit = {
        fileImportLauncher.launch(
            arrayOf(
                "application/pdf",
                "application/msword",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "application/vnd.ms-powerpoint",
                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                "application/vnd.ms-excel",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "application/vnd.ms-excel.sheet.macroenabled.12",
                "text/plain",
                "*/*"
            )
        )
    }

    val animationsEnabled = uiState.settings.animationsEnabled

    DocVaultTheme(
        darkTheme = isDarkTheme,
        useMaterialUi = uiState.settings.useMaterialUi,
        useMaterialIcons = uiState.settings.useMaterialIcons,
        animationsEnabled = animationsEnabled
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            NavHost(
                navController = navController,
                startDestination = if (startedFromExternalOpen) ROUTE_EXTERNAL_LOADING else ROUTE_HOME,
                enterTransition = {
                    if (!animationsEnabled || initialState.destination.route == ROUTE_EXTERNAL_LOADING) {
                        EnterTransition.None
                    } else {
                        slideInHorizontally(
                            initialOffsetX = { (it * 0.24f).toInt() },
                            animationSpec = tween(AppMotionPolicy.WINDOW_DURATION_MS, easing = AppMotionPolicy.SmoothEasing)
                        ) + fadeIn(tween(240, easing = AppMotionPolicy.SmoothEasing)) + scaleIn(
                            initialScale = 0.95f,
                            animationSpec = tween(AppMotionPolicy.WINDOW_DURATION_MS, easing = AppMotionPolicy.SmoothEasing)
                        )
                    }
                },
                exitTransition = {
                    if (!animationsEnabled || initialState.destination.route == ROUTE_EXTERNAL_LOADING) {
                        ExitTransition.None
                    } else {
                        slideOutHorizontally(
                            targetOffsetX = { -(it * 0.14f).toInt() },
                            animationSpec = tween(AppMotionPolicy.WINDOW_DURATION_MS, easing = AppMotionPolicy.SmoothEasing)
                        ) + fadeOut(tween(220, easing = AppMotionPolicy.SmoothEasing), targetAlpha = 0.72f)
                    }
                },
                popEnterTransition = {
                    if (animationsEnabled) {
                        slideInHorizontally(
                            initialOffsetX = { -(it * 0.14f).toInt() },
                            animationSpec = tween(AppMotionPolicy.WINDOW_DURATION_MS, easing = AppMotionPolicy.SmoothEasing)
                        ) + fadeIn(tween(220, easing = AppMotionPolicy.SmoothEasing), initialAlpha = 0.72f)
                    } else {
                        EnterTransition.None
                    }
                },
                popExitTransition = {
                    if (animationsEnabled) {
                        slideOutHorizontally(
                            targetOffsetX = { (it * 0.24f).toInt() },
                            animationSpec = tween(AppMotionPolicy.WINDOW_DURATION_MS, easing = AppMotionPolicy.SmoothEasing)
                        ) + fadeOut(tween(220, easing = AppMotionPolicy.SmoothEasing)) + scaleOut(
                            targetScale = 0.95f,
                            animationSpec = tween(AppMotionPolicy.WINDOW_DURATION_MS, easing = AppMotionPolicy.SmoothEasing)
                        )
                    } else {
                        ExitTransition.None
                    }
                }
            ) {
                composable(ROUTE_EXTERNAL_LOADING) {
                    BackHandler {
                        viewModel.clearExternalDoc()
                        activity?.finish()
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                    )
                }

                composable(ROUTE_HOME) {
                    HomeScreen(
                        uiState = uiState,
                        isDarkTheme = isDarkTheme,
                        onSelectCategory = viewModel::selectCategory,
                        onCycleThemeMode = { viewModel.cycleThemeMode(uiState.settings.themeMode) },
                        onSelectSort = viewModel::setSortOption,
                        onToggleSearch = viewModel::toggleSearch,
                        onCloseSearch = viewModel::closeSearch,
                        onSearchQueryChange = viewModel::setSearchQuery,
                        onOpenSettings = {
                            navController.navigate(ROUTE_SETTINGS) { launchSingleTop = true }
                        },
                        onOpenDocument = { doc ->
                            closeAppOnViewerBack = false
                            viewModel.recordDocumentOpened(doc)
                            val encodedId = encodeNavDocId(doc.id)
                            navController.navigate("viewer/$encodedId") {
                                launchSingleTop = true
                            }
                        },
                        onToggleSelection = viewModel::toggleSelection,
                        onStartSelection = viewModel::startSelectionWith,
                        onSelectAll = viewModel::selectAllInCurrentCategory,
                        onClearSelection = viewModel::clearSelection,
                        onRenameDocument = { doc, name -> viewModel.renameDocument(doc, name) },
                        onDeleteDocuments = { docs -> viewModel.deleteDocuments(docs) },
                        onRequestStorageAccess = requestStorageAccess,
                        onPullRefresh = viewModel::pullToRefreshDocuments,
                        onShowAllDocTypes = { viewModel.setAllDocTypesVisible(true) },
                        suppressPermissionDialog = showAppOpenLoading,
                        syncSystemBars = !showAppOpenLoading && currentRoute == ROUTE_HOME
                    )
                }

                composable(
                    route = ROUTE_VIEWER,
                    arguments = listOf(navArgument("docId") { type = NavType.StringType })
                ) { backStackEntry ->
                    val encodedId = backStackEntry.arguments?.getString("docId").orEmpty()
                    val docId = decodeNavDocId(encodedId)
                    val document = viewModel.findDocumentById(docId)

                    if (document == null) {
                        LaunchedEffect(docId) {
                            viewModel.clearExternalDoc()
                            if (closeAppOnViewerBack) {
                                activity?.finish()
                            } else {
                                navController.popBackStack()
                            }
                        }
                    } else {
                        DocumentViewerScreen(
                            document = document,
                            settings = uiState.settings,
                            isDarkTheme = isDarkTheme,
                            onBack = {
                                viewModel.clearExternalDoc()
                                if (closeAppOnViewerBack) {
                                    activity?.finish()
                                } else {
                                    navController.popBackStack()
                                }
                            },
                            onRenameDocument = { doc, newName, onRenamed ->
                                viewModel.renameDocument(doc, newName, onRenamed)
                            },
                            onDeleteDocument = { doc, onDeleted ->
                                viewModel.deleteDocuments(listOf(doc), onDeleted)
                            },
                            onSavePageViewMode = viewModel::setPageViewModeForType,
                            onSaveRenderFormat = viewModel::setRenderFormatForType,
                            onSaveDocumentOrientation = viewModel::setViewOrientationForType,
                            onSaveOrgZoomScale = viewModel::setOrgZoomScaleForType,
                            syncSystemBars = !showAppOpenLoading && currentRoute == ROUTE_VIEWER
                        )
                    }
                }

                composable(ROUTE_SETTINGS) {
                    SettingsScreen(
                        settings = uiState.settings,
                        isDarkTheme = isDarkTheme,
                        hasReadPermission = uiState.hasDocumentReadPermission,
                        hasWritePermission = uiState.hasDocumentWritePermission,
                        hasFullStorageAccess = uiState.hasFullStorageAccess,
                        dotFolderDocCount = uiState.dotFolderDocCount,
                        countsByType = uiState.rawCountsByType,
                        cacheSizeBytes = uiState.cacheSizeBytes,
                        onBack = { navController.popBackStack() },
                        onSetUseMaterialUi = viewModel::setUseMaterialUi,
                        onSetUseMaterialIcons = viewModel::setUseMaterialIcons,
                        onSetUsePillTopBar = viewModel::setUsePillTopBar,
                        onSetUseColorfulTopBar = viewModel::setUseColorfulTopBar,
                        onSetAnimationsEnabled = viewModel::setAnimationsEnabled,
                        onSetDocTypeVisible = viewModel::setDocTypeVisible,
                        onSetScanDotFolders = viewModel::setScanDotFolders,
                        onSetAutoCleanRenderCache = viewModel::setAutoCleanRenderCache,
                        onSetPdfPageViewMode = viewModel::setPdfPageViewMode,
                        onSetPdfViewOrientation = viewModel::setPdfViewOrientation,
                        onSetPdfInvertInDarkMode = viewModel::setPdfInvertInDarkMode,
                        onSetPdfDoubleTapZoom = viewModel::setPdfDoubleTapZoom,
                        onSetPdfRenderQuality = viewModel::setPdfRenderQuality,
                        onSetPdfRememberLastPage = viewModel::setPdfRememberLastPage,
                        onSetPdfKeepScreenOn = viewModel::setPdfKeepScreenOn,
                        onSetDocxRenderFormat = viewModel::setDocxRenderFormat,
                        onSetDocxPageViewMode = viewModel::setDocxPageViewMode,
                        onSetDocxViewOrientation = viewModel::setDocxViewOrientation,
                        onSetDocxFontSizeSp = viewModel::setDocxFontSizeSp,
                        onSetDocxLineSpacing = viewModel::setDocxLineSpacing,
                        onSetDocxJustifyText = viewModel::setDocxJustifyText,
                        onSetDocxDarkPaperInDarkMode = viewModel::setDocxDarkPaperInDarkMode,
                        onSetXlsxRenderFormat = viewModel::setXlsxRenderFormat,
                        onSetXlsxPageViewMode = viewModel::setXlsxPageViewMode,
                        onSetXlsxViewOrientation = viewModel::setXlsxViewOrientation,
                        onSetShowExcelGridlines = viewModel::setShowExcelGridlines,
                        onSetXlsxFontSizeSp = viewModel::setXlsxFontSizeSp,
                        onSetXlsxWrapCellText = viewModel::setXlsxWrapCellText,
                        onSetXlsxHighlightHeaderRow = viewModel::setXlsxHighlightHeaderRow,
                        onSetXlsxAlternateRowShading = viewModel::setXlsxAlternateRowShading,
                        onSetPptRenderFormat = viewModel::setPptRenderFormat,
                        onSetPptPageViewMode = viewModel::setPptPageViewMode,
                        onSetPptViewOrientation = viewModel::setPptViewOrientation,
                        onSetShowPptSpeakerNotes = viewModel::setShowPptSpeakerNotes,
                        onSetPptFontSizeSp = viewModel::setPptFontSizeSp,
                        onSetPptShowSlideNumbers = viewModel::setPptShowSlideNumbers,
                        onSetPptKeepScreenOn = viewModel::setPptKeepScreenOn,
                        onSetTextRenderFormat = viewModel::setTextRenderFormat,
                        onSetTextPageViewMode = viewModel::setTextPageViewMode,
                        onSetTextViewOrientation = viewModel::setTextViewOrientation,
                        onSetShowLineNumbers = viewModel::setShowLineNumbers,
                        onSetTextWordWrap = viewModel::setTextWordWrap,
                        onSetTextMonospace = viewModel::setTextMonospace,
                        onSetTextFontSizeSp = viewModel::setTextFontSizeSp,
                        onSetTextTabSize = viewModel::setTextTabSize,
                        onSetTextLineSpacing = viewModel::setTextLineSpacing,
                        onSetTextLinesPerPage = viewModel::setTextLinesPerPage,
                        onRequestStorageAccess = requestStorageAccess,
                        onPickCustomFolder = { folderPickerLauncher.launch(null) },
                        onRemoveCustomFolder = viewModel::removeSafFolder,
                        onImportFile = openImportFile,
                        onRescanNow = { viewModel.refreshStorageAccessAndScan(userInitiated = true) },
                        onClearCache = viewModel::clearCache,
                        syncSystemBars = !showAppOpenLoading && currentRoute == ROUTE_SETTINGS
                    )
                }
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .padding(bottom = if (uiState.isSelectionMode) 64.dp else 12.dp)
            )

            AnimatedVisibility(
                visible = showAppOpenLoading,
                enter = fadeIn(tween(0)),
                exit = if (animationsEnabled) {
                    fadeOut(tween(260, easing = AppMotionPolicy.SmoothEasing)) + scaleOut(
                        targetScale = 1.03f,
                        animationSpec = tween(260, easing = AppMotionPolicy.SmoothEasing)
                    )
                } else {
                    ExitTransition.None
                }
            ) {
                AppOpenLoadingScreen(
                    onFinished = { showAppOpenLoading = false },
                    syncSystemBars = showAppOpenLoading
                )
            }
        }
    }
}

private fun takePersistableReadOrWritePermission(contentResolver: ContentResolver, uri: Uri) {
    val readWriteFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    runCatching {
        contentResolver.takePersistableUriPermission(uri, readWriteFlags)
    }.onFailure {
        runCatching {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }
}
