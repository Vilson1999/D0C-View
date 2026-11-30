package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.R
import com.example.model.AppSettings
import com.example.model.DocType
import com.example.model.DocumentViewOrientation
import com.example.model.OfficeRenderFormat
import com.example.model.PageViewMode
import com.example.model.PdfRenderQuality
import com.example.model.ThemeMode
import com.example.model.formatFileSize
import com.example.ui.components.AppIcons
import com.example.ui.components.DocViewerAppIcon
import com.example.ui.components.TopBarActionButton
import com.example.ui.components.docTypeIcon
import com.example.ui.theme.AppMotion
import com.example.ui.theme.AppMotionPolicy
import com.example.ui.theme.DocPillColor
import com.example.ui.theme.ExcelPillColor
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.ui.theme.LocalMaterialIconsEnabled
import com.example.ui.theme.LocalMaterialUiEnabled
import com.example.ui.theme.NavigationBarSideBackdrop
import com.example.ui.theme.PdfPillColor
import com.example.ui.theme.PptPillColor
import com.example.ui.theme.SyncSystemBarsAppearance
import com.example.ui.theme.SystemBarContrastPolicy
import com.example.ui.theme.TextPillColor
import com.example.ui.theme.bouncyPressScale
import kotlin.math.roundToInt

private enum class SettingsFolderId(
    val title: String,
    val testTag: String,
    val color: Color,
    val itemCount: Int
) {
    PDF("PDF", "folder_pdf", PdfPillColor, 7),
    DOCX("DOC / DOCX", "folder_docx", DocPillColor, 7),
    XLSX("XLS / XLSX", "folder_xlsx", ExcelPillColor, 8),
    PPT("PPT / PPTX", "folder_ppt", PptPillColor, 7),
    TEXT("TEXT", "folder_text", TextPillColor, 10),
    DOC_VISIBILITY("Home Screen Documents", "folder_doc_visibility", PdfPillColor, DocType.entries.size),
    APPEARANCE("Appearance & Reader UI", "folder_appearance", DocPillColor, 7),
    STORAGE("Storage & Scanning", "folder_storage", PptPillColor, 5),
    CACHE("Cache & Optimization", "folder_compression", TextPillColor, 2)
}

@Composable
fun SettingsScreen(
    settings: AppSettings,
    isDarkTheme: Boolean,
    hasReadPermission: Boolean,
    hasWritePermission: Boolean,
    hasFullStorageAccess: Boolean,
    dotFolderDocCount: Int,
    countsByType: Map<DocType, Int>,
    cacheSizeBytes: Long,
    onBack: () -> Unit,
    onSetUseMaterialUi: (Boolean) -> Unit,
    onSetUseMaterialIcons: (Boolean) -> Unit,
    onSetUsePillTopBar: (Boolean) -> Unit,
    onSetUseColorfulTopBar: (Boolean) -> Unit,
    onSetAnimationsEnabled: (Boolean) -> Unit,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetDocTypeVisible: (DocType, Boolean) -> Unit,
    onSetScanDotFolders: (Boolean) -> Unit,
    onSetAutoHideReaderUi: (Boolean) -> Unit,
    onSetAutoCleanRenderCache: (Boolean) -> Unit,
    // PDF folder
    onSetPdfPageViewMode: (PageViewMode) -> Unit,
    onSetPdfViewOrientation: (DocumentViewOrientation) -> Unit,
    onSetPdfInvertInDarkMode: (Boolean) -> Unit,
    onSetPdfDoubleTapZoom: (Float) -> Unit,
    onSetPdfRenderQuality: (PdfRenderQuality) -> Unit,
    onSetPdfRememberLastPage: (Boolean) -> Unit,
    onSetPdfKeepScreenOn: (Boolean) -> Unit,
    // DOCX folder
    onSetDocxRenderFormat: (OfficeRenderFormat) -> Unit,
    onSetDocxPageViewMode: (PageViewMode) -> Unit,
    onSetDocxViewOrientation: (DocumentViewOrientation) -> Unit,
    onSetDocxFontSizeSp: (Float) -> Unit,
    onSetDocxLineSpacing: (Float) -> Unit,
    onSetDocxJustifyText: (Boolean) -> Unit,
    onSetDocxDarkPaperInDarkMode: (Boolean) -> Unit,
    // XLSX folder
    onSetXlsxRenderFormat: (OfficeRenderFormat) -> Unit,
    onSetXlsxPageViewMode: (PageViewMode) -> Unit,
    onSetXlsxViewOrientation: (DocumentViewOrientation) -> Unit,
    onSetShowExcelGridlines: (Boolean) -> Unit,
    onSetXlsxFontSizeSp: (Float) -> Unit,
    onSetXlsxWrapCellText: (Boolean) -> Unit,
    onSetXlsxHighlightHeaderRow: (Boolean) -> Unit,
    onSetXlsxAlternateRowShading: (Boolean) -> Unit,
    // PPT folder
    onSetPptRenderFormat: (OfficeRenderFormat) -> Unit,
    onSetPptPageViewMode: (PageViewMode) -> Unit,
    onSetPptViewOrientation: (DocumentViewOrientation) -> Unit,
    onSetShowPptSpeakerNotes: (Boolean) -> Unit,
    onSetPptFontSizeSp: (Float) -> Unit,
    onSetPptShowSlideNumbers: (Boolean) -> Unit,
    onSetPptKeepScreenOn: (Boolean) -> Unit,
    // TEXT folder
    onSetTextRenderFormat: (OfficeRenderFormat) -> Unit,
    onSetTextPageViewMode: (PageViewMode) -> Unit,
    onSetTextViewOrientation: (DocumentViewOrientation) -> Unit,
    onSetShowLineNumbers: (Boolean) -> Unit,
    onSetTextWordWrap: (Boolean) -> Unit,
    onSetTextMonospace: (Boolean) -> Unit,
    onSetTextFontSizeSp: (Float) -> Unit,
    onSetTextTabSize: (Int) -> Unit,
    onSetTextLineSpacing: (Float) -> Unit,
    onSetTextLinesPerPage: (Int) -> Unit,
    // Storage & Cache actions
    onRequestStorageAccess: () -> Unit,
    onPickCustomFolder: () -> Unit,
    onRemoveCustomFolder: (String) -> Unit,
    onImportFile: () -> Unit,
    onRescanNow: () -> Unit,
    onClearCache: () -> Unit,
    syncSystemBars: Boolean = true
) {
    var activeFolder by rememberSaveable { mutableStateOf<SettingsFolderId?>(null) }

    val materialIconsEnabled = LocalMaterialIconsEnabled.current
    val animationsEnabled = LocalAnimationsEnabled.current
    val usePillTopBar = settings.usePillTopBar
    val useColorfulTopBar = settings.useColorfulTopBar
    val topBarAccentColor = activeFolder?.color ?: MaterialTheme.colorScheme.primary
    val targetTopBarColor = if (useColorfulTopBar) {
        val base = activeFolder?.color ?: MaterialTheme.colorScheme.primary
        if (isDarkTheme) lerp(base, Color.Black, 0.20f) else lerp(base, Color.White, 0.20f)
    } else {
        if (usePillTopBar) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.background
    }
    val topBarColor by animateColorAsState(
        targetValue = targetTopBarColor,
        animationSpec = AppMotionPolicy.smoothTween(animationsEnabled, durationMillis = 240),
        label = "settingsTopBarColor"
    )
    val topBarContentColor by animateColorAsState(
        targetValue = if (useColorfulTopBar) {
            if (SystemBarContrastPolicy.shouldUseDarkIcons(targetTopBarColor.luminance())) {
                MaterialTheme.colorScheme.onBackground
            } else {
                Color.White
            }
        } else {
            MaterialTheme.colorScheme.onBackground
        },
        animationSpec = AppMotionPolicy.smoothTween(animationsEnabled, durationMillis = 240),
        label = "settingsTopBarContentColor"
    )
    val subtitleColor = if (useColorfulTopBar) {
        topBarContentColor.copy(alpha = 0.78f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val statusBarColor = if (usePillTopBar) MaterialTheme.colorScheme.background else topBarColor
    val bottomBarColor = MaterialTheme.colorScheme.background
    if (syncSystemBars) {
        SyncSystemBarsAppearance(
            statusBarColor = statusBarColor,
            navigationBarColor = bottomBarColor
        )
    }

    val handleBack = {
        if (activeFolder != null) {
            activeFolder = null
        } else {
            onBack()
        }
    }

    BackHandler(onBack = handleBack)

    Box(modifier = Modifier.fillMaxSize()) {
    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Surface(
                color = if (usePillTopBar) MaterialTheme.colorScheme.background else topBarColor,
                tonalElevation = 0.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                val insetsModifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.statusBars.union(
                            WindowInsets.displayCutout.only(
                                WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                            )
                        )
                    )
                    .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal))

                if (usePillTopBar) {
                    Box(
                        modifier = insetsModifier
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = topBarColor,
                            contentColor = topBarContentColor,
                            border = if (!useColorfulTopBar) {
                                BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            } else {
                                null
                            },
                            shadowElevation = 4.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_topbar_pill")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .padding(start = 8.dp, end = 16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TopBarActionButton(
                                    onClick = handleBack,
                                    accentColor = topBarAccentColor,
                                    plainTint = topBarContentColor,
                                    buttonSize = 36.dp,
                                    cornerRadius = 10.dp,
                                    modifier = Modifier.testTag("settings_back_button")
                                ) { iconTint ->
                                    Icon(
                                        imageVector = AppIcons.arrowBack(),
                                        contentDescription = "Back",
                                        tint = iconTint,
                                        modifier = Modifier.size(AppIcons.scaledSize(22.dp))
                                    )
                                }
                                val currentFolder = activeFolder
                                AnimatedContent(
                                    targetState = currentFolder,
                                    transitionSpec = {
                                        if (!animationsEnabled) {
                                            EnterTransition.None togetherWith ExitTransition.None
                                        } else {
                                            (fadeIn(tween(200, easing = AppMotionPolicy.SmoothEasing)) +
                                                scaleIn(
                                                    initialScale = 0.72f,
                                                    animationSpec = spring(
                                                        dampingRatio = AppMotionPolicy.BOUNCY_DAMPING_RATIO,
                                                        stiffness = Spring.StiffnessMedium
                                                    )
                                                )).togetherWith(
                                                fadeOut(tween(120)) + scaleOut(targetScale = 0.75f, animationSpec = tween(120))
                                            )
                                        }
                                    },
                                    label = "settingsPillTopBarBadge"
                                ) { folderForBadge ->
                                    if (folderForBadge != null) {
                                        val badgeColors = AppIcons.styledColors(folderForBadge.color)
                                        Surface(
                                            shape = if (materialIconsEnabled) RoundedCornerShape(8.dp) else CircleShape,
                                            color = if (materialIconsEnabled) {
                                                badgeColors.background
                                            } else if (useColorfulTopBar) {
                                                topBarContentColor.copy(alpha = 0.16f)
                                            } else {
                                                folderForBadge.color.copy(alpha = 0.16f)
                                            },
                                            border = if (materialIconsEnabled) {
                                                BorderStroke(0.8.dp, badgeColors.icon.copy(alpha = 0.18f))
                                            } else {
                                                null
                                            },
                                            modifier = Modifier
                                                .padding(start = 8.dp)
                                                .size(28.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = folderIconFor(folderForBadge),
                                                    contentDescription = null,
                                                    tint = if (materialIconsEnabled) {
                                                        badgeColors.icon
                                                    } else if (useColorfulTopBar) {
                                                        topBarContentColor
                                                    } else {
                                                        folderForBadge.color
                                                    },
                                                    modifier = Modifier.size(AppIcons.scaledSize(15.dp))
                                                )
                                            }
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = 10.dp, end = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = currentFolder?.title ?: "Settings",
                                        style = MaterialTheme.typography.titleLarge.copy(
                                            fontSize = 20.sp,
                                            lineHeight = 24.sp
                                        ),
                                        color = topBarContentColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = if (currentFolder != null) {
                                            "${currentFolder.itemCount} settings"
                                        } else {
                                            "Select a folder"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = subtitleColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = insetsModifier
                            .height(64.dp)
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TopBarActionButton(
                            onClick = handleBack,
                            accentColor = topBarAccentColor,
                            plainTint = topBarContentColor,
                            buttonSize = if (materialIconsEnabled) 38.dp else 44.dp,
                            cornerRadius = 10.dp,
                            modifier = Modifier.testTag("settings_back_button")
                        ) { iconTint ->
                            Icon(
                                imageVector = AppIcons.arrowBack(),
                                contentDescription = "Back",
                                tint = iconTint,
                                modifier = Modifier.size(AppIcons.scaledSize(24.dp))
                            )
                        }
                        val currentFolder = activeFolder
                        AnimatedContent(
                            targetState = currentFolder,
                            transitionSpec = {
                                if (!animationsEnabled) {
                                    EnterTransition.None togetherWith ExitTransition.None
                                } else {
                                    (fadeIn(tween(200, easing = AppMotionPolicy.SmoothEasing)) +
                                        scaleIn(
                                            initialScale = 0.72f,
                                            animationSpec = spring(
                                                dampingRatio = AppMotionPolicy.BOUNCY_DAMPING_RATIO,
                                                stiffness = Spring.StiffnessMedium
                                            )
                                        )).togetherWith(
                                        fadeOut(tween(120)) + scaleOut(targetScale = 0.75f, animationSpec = tween(120))
                                    )
                                }
                            },
                            label = "settingsFlatTopBarBadge"
                        ) { folderForBadge ->
                            if (folderForBadge != null) {
                                val badgeColors = AppIcons.styledColors(folderForBadge.color)
                                Surface(
                                    shape = RoundedCornerShape(if (materialIconsEnabled) 8.dp else 7.dp),
                                    color = if (materialIconsEnabled) {
                                        badgeColors.background
                                    } else if (useColorfulTopBar) {
                                        topBarContentColor.copy(alpha = 0.16f)
                                    } else {
                                        folderForBadge.color.copy(alpha = 0.16f)
                                    },
                                    border = if (materialIconsEnabled) {
                                        BorderStroke(0.8.dp, badgeColors.icon.copy(alpha = 0.18f))
                                    } else {
                                        null
                                    },
                                    modifier = Modifier
                                        .padding(start = 8.dp)
                                        .size(28.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = folderIconFor(folderForBadge),
                                            contentDescription = null,
                                            tint = if (materialIconsEnabled) {
                                                badgeColors.icon
                                            } else if (useColorfulTopBar) {
                                                topBarContentColor
                                            } else {
                                                folderForBadge.color
                                            },
                                            modifier = Modifier.size(AppIcons.scaledSize(15.dp))
                                        )
                                    }
                                }
                            }
                        }
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 10.dp, end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = currentFolder?.title ?: "Settings",
                                style = MaterialTheme.typography.titleLarge,
                                color = topBarContentColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (currentFolder != null) {
                                    "${currentFolder.itemCount} settings"
                                } else {
                                    "Select a folder"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = subtitleColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        },
        bottomBar = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(bottomBarColor)
                    .windowInsetsBottomHeight(WindowInsets.navigationBars)
            )
        }
    ) { innerPadding ->
        AnimatedContent(
            targetState = activeFolder,
            transitionSpec = {
                AppMotion.smoothSlideHorizontalTransform(
                    animationsEnabled = animationsEnabled,
                    forward = targetState != null
                )
            },
            label = "settingsFolderNavigation",
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal))
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .clipToBounds()
        ) { folder ->
            if (folder == null) {
                SettingsFoldersOverview(
                    settings = settings,
                    hasReadPermission = hasReadPermission,
                    hasWritePermission = hasWritePermission,
                    onOpenFolder = { activeFolder = it }
                )
            } else {
                SettingsFolderDetailScreen(
                    folder = folder,
                    settings = settings,
                    hasReadPermission = hasReadPermission,
                    hasWritePermission = hasWritePermission,
                    hasFullStorageAccess = hasFullStorageAccess,
                    dotFolderDocCount = dotFolderDocCount,
                    countsByType = countsByType,
                    cacheSizeBytes = cacheSizeBytes,
                    onSetUseMaterialUi = onSetUseMaterialUi,
                    onSetUseMaterialIcons = onSetUseMaterialIcons,
                    onSetUsePillTopBar = onSetUsePillTopBar,
                    onSetUseColorfulTopBar = onSetUseColorfulTopBar,
                    onSetAnimationsEnabled = onSetAnimationsEnabled,
                    onSetThemeMode = onSetThemeMode,
                    onSetDocTypeVisible = onSetDocTypeVisible,
                    onSetScanDotFolders = onSetScanDotFolders,
                    onSetAutoHideReaderUi = onSetAutoHideReaderUi,
                    onSetAutoCleanRenderCache = onSetAutoCleanRenderCache,
                    onSetPdfPageViewMode = onSetPdfPageViewMode,
                    onSetPdfViewOrientation = onSetPdfViewOrientation,
                    onSetPdfInvertInDarkMode = onSetPdfInvertInDarkMode,
                    onSetPdfDoubleTapZoom = onSetPdfDoubleTapZoom,
                    onSetPdfRenderQuality = onSetPdfRenderQuality,
                    onSetPdfRememberLastPage = onSetPdfRememberLastPage,
                    onSetPdfKeepScreenOn = onSetPdfKeepScreenOn,
                    onSetDocxRenderFormat = onSetDocxRenderFormat,
                    onSetDocxPageViewMode = onSetDocxPageViewMode,
                    onSetDocxViewOrientation = onSetDocxViewOrientation,
                    onSetDocxFontSizeSp = onSetDocxFontSizeSp,
                    onSetDocxLineSpacing = onSetDocxLineSpacing,
                    onSetDocxJustifyText = onSetDocxJustifyText,
                    onSetDocxDarkPaperInDarkMode = onSetDocxDarkPaperInDarkMode,
                    onSetXlsxRenderFormat = onSetXlsxRenderFormat,
                    onSetXlsxPageViewMode = onSetXlsxPageViewMode,
                    onSetXlsxViewOrientation = onSetXlsxViewOrientation,
                    onSetShowExcelGridlines = onSetShowExcelGridlines,
                    onSetXlsxFontSizeSp = onSetXlsxFontSizeSp,
                    onSetXlsxWrapCellText = onSetXlsxWrapCellText,
                    onSetXlsxHighlightHeaderRow = onSetXlsxHighlightHeaderRow,
                    onSetXlsxAlternateRowShading = onSetXlsxAlternateRowShading,
                    onSetPptRenderFormat = onSetPptRenderFormat,
                    onSetPptPageViewMode = onSetPptPageViewMode,
                    onSetPptViewOrientation = onSetPptViewOrientation,
                    onSetShowPptSpeakerNotes = onSetShowPptSpeakerNotes,
                    onSetPptFontSizeSp = onSetPptFontSizeSp,
                    onSetPptShowSlideNumbers = onSetPptShowSlideNumbers,
                    onSetPptKeepScreenOn = onSetPptKeepScreenOn,
                    onSetTextRenderFormat = onSetTextRenderFormat,
                    onSetTextPageViewMode = onSetTextPageViewMode,
                    onSetTextViewOrientation = onSetTextViewOrientation,
                    onSetShowLineNumbers = onSetShowLineNumbers,
                    onSetTextWordWrap = onSetTextWordWrap,
                    onSetTextMonospace = onSetTextMonospace,
                    onSetTextFontSizeSp = onSetTextFontSizeSp,
                    onSetTextTabSize = onSetTextTabSize,
                    onSetTextLineSpacing = onSetTextLineSpacing,
                    onSetTextLinesPerPage = onSetTextLinesPerPage,
                    onRequestStorageAccess = onRequestStorageAccess,
                    onPickCustomFolder = onPickCustomFolder,
                    onRemoveCustomFolder = onRemoveCustomFolder,
                    onImportFile = onImportFile,
                    onRescanNow = onRescanNow,
                    onClearCache = onClearCache
                )
            }
        }
    }
    NavigationBarSideBackdrop(color = bottomBarColor)
    }
}

@Composable
private fun folderIconFor(folder: SettingsFolderId): ImageVector = when (folder) {
    SettingsFolderId.PDF -> docTypeIcon(DocType.PDF)
    SettingsFolderId.DOCX -> docTypeIcon(DocType.DOC)
    SettingsFolderId.XLSX -> docTypeIcon(DocType.EXCEL)
    SettingsFolderId.PPT -> docTypeIcon(DocType.PPT)
    SettingsFolderId.TEXT -> docTypeIcon(DocType.TEXT)
    SettingsFolderId.DOC_VISIBILITY -> AppIcons.folder()
    SettingsFolderId.APPEARANCE -> AppIcons.palette()
    SettingsFolderId.STORAGE -> AppIcons.storage()
    SettingsFolderId.CACHE -> AppIcons.folder()
}

@Composable
private fun SettingsFoldersOverview(
    settings: AppSettings,
    hasReadPermission: Boolean,
    hasWritePermission: Boolean,
    onOpenFolder: (SettingsFolderId) -> Unit
) {
    val visibleCount = settings.visibleDocTypes.size
    val safFoldersCount = settings.customFolderUris.size
    val storageStatus = when {
        hasReadPermission && hasWritePermission -> "All files granted"
        hasReadPermission -> "Read only"
        else -> "Permission needed"
    }
    val folderStatusLabel = if (safFoldersCount > 0) {
        "$storageStatus • $safFoldersCount folder(s)"
    } else {
        storageStatus
    }
    val appearanceSummary = buildString {
        append(settings.themeMode.label.removeSuffix(" Mode"))
        append(if (settings.usePillTopBar) " • Pill Topbar" else " • Flat Topbar")
        if (settings.useColorfulTopBar) append(" • Colourfull")
        append(if (settings.animationsEnabled) " • Animation" else " • Static")
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item(key = SettingsFolderId.APPEARANCE.name) {
            SettingsFolderCard(
                folder = SettingsFolderId.APPEARANCE,
                subtitle = appearanceSummary,
                onClick = { onOpenFolder(SettingsFolderId.APPEARANCE) }
            )
        }

        item(key = SettingsFolderId.DOC_VISIBILITY.name) {
            SettingsFolderCard(
                folder = SettingsFolderId.DOC_VISIBILITY,
                subtitle = "Show or hide home screen pills ($visibleCount/${DocType.entries.size} shown)",
                onClick = { onOpenFolder(SettingsFolderId.DOC_VISIBILITY) }
            )
        }

        item(key = SettingsFolderId.PDF.name) {
            val zoomLabel = if (settings.pdfDoubleTapZoom < 1.75f) "1.5" else settings.pdfDoubleTapZoom.roundToInt().toString()
            SettingsFolderCard(
                folder = SettingsFolderId.PDF,
                subtitle = "${settings.pdfPageViewMode.label.removeSuffix(" View")} • ${settings.pdfRenderQuality.label} • Zoom ${zoomLabel}x" +
                    if (settings.pdfRememberLastPage) " • Resume" else "" +
                    if (settings.pdfInvertInDarkMode) " • Dark Invert" else "",
                onClick = { onOpenFolder(SettingsFolderId.PDF) }
            )
        }

        item(key = SettingsFolderId.DOCX.name) {
            SettingsFolderCard(
                folder = SettingsFolderId.DOCX,
                subtitle = "${settings.docxRenderFormat.shortLabel} • ${settings.docxPageViewMode.label.removeSuffix(" View")} • ${settings.docxFontSizeSp.roundToInt()}sp" +
                    if (settings.docxJustifyText) " • Justify" else "" +
                    if (settings.docxDarkPaperInDarkMode) " • Dark Paper" else "",
                onClick = { onOpenFolder(SettingsFolderId.DOCX) }
            )
        }

        item(key = SettingsFolderId.XLSX.name) {
            SettingsFolderCard(
                folder = SettingsFolderId.XLSX,
                subtitle = "${settings.xlsxRenderFormat.shortLabel} • ${settings.xlsxPageViewMode.label.removeSuffix(" View")} • ${settings.xlsxFontSizeSp.roundToInt()}sp" +
                    if (settings.showExcelGridlines) " • Grid" else "" +
                    if (settings.xlsxWrapCellText) " • Wrap" else "",
                onClick = { onOpenFolder(SettingsFolderId.XLSX) }
            )
        }

        item(key = SettingsFolderId.PPT.name) {
            SettingsFolderCard(
                folder = SettingsFolderId.PPT,
                subtitle = "${settings.pptRenderFormat.shortLabel} • ${settings.pptPageViewMode.label.removeSuffix(" View")} • ${settings.pptFontSizeSp.roundToInt()}sp" +
                    if (settings.showPptSpeakerNotes) " • Notes" else "" +
                    if (settings.pptKeepScreenOn) " • Awake" else "",
                onClick = { onOpenFolder(SettingsFolderId.PPT) }
            )
        }

        item(key = SettingsFolderId.TEXT.name) {
            SettingsFolderCard(
                folder = SettingsFolderId.TEXT,
                subtitle = "${settings.textRenderFormat.shortLabel} • ${settings.textPageViewMode.label.removeSuffix(" View")} • ${settings.textFontSizeSp.roundToInt()}sp • Tab ${settings.textTabSize}" +
                    if (settings.showLineNumbers) " • Line #" else "",
                onClick = { onOpenFolder(SettingsFolderId.TEXT) }
            )
        }

        item(key = SettingsFolderId.STORAGE.name) {
            SettingsFolderCard(
                folder = SettingsFolderId.STORAGE,
                subtitle = "$folderStatusLabel • Hidden scan ${if (settings.scanDotFolders) "On" else "Off"} • SAF folders",
                onClick = { onOpenFolder(SettingsFolderId.STORAGE) }
            )
        }

        item(key = SettingsFolderId.CACHE.name) {
            SettingsFolderCard(
                folder = SettingsFolderId.CACHE,
                subtitle = "Low-storage lossless fast cache",
                onClick = { onOpenFolder(SettingsFolderId.CACHE) }
            )
        }

        item(key = "settings_app_info_footer") {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 700.dp)
                    .padding(top = 4.dp, bottom = 8.dp)
                    .testTag("settings_app_info_footer")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DocViewerAppIcon(
                        size = 56.dp,
                        modifier = Modifier.testTag("settings_app_icon")
                    )
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .testTag("settings_app_name")
                    )
                    Text(
                        text = "Developer: ${stringResource(R.string.developer_name)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("settings_developer_name")
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                    ) {
                        Text(
                            text = "Version ${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                                .testTag("settings_app_version")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsFolderCard(
    folder: SettingsFolderId,
    subtitle: String,
    onClick: () -> Unit
) {
    val materialUi = LocalMaterialUiEnabled.current
    val interactionSource = androidx.compose.runtime.remember { MutableInteractionSource() }
    val folderBg = if (materialUi) {
        MaterialTheme.colorScheme.surfaceContainerLow
    } else {
        MaterialTheme.colorScheme.surface
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = folderBg,
        tonalElevation = if (materialUi) 1.dp else 0.dp,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .bouncyPressScale(
                interactionSource = interactionSource,
                pressedScale = 0.96f,
                dampingRatio = AppMotionPolicy.BOUNCY_DAMPING_RATIO
            )
            .fillMaxWidth()
            .widthIn(max = 700.dp)
            .testTag(folder.testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .clickable(
                    interactionSource = interactionSource,
                    indication = androidx.compose.material3.ripple(),
                    onClick = onClick
                )
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = folder.color.copy(alpha = 0.14f),
                modifier = Modifier.size(42.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = folderIconFor(folder),
                        contentDescription = null,
                        tint = folder.color,
                        modifier = Modifier.size(AppIcons.scaledSize(22.dp))
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = folder.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            text = "${folder.itemCount}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = AppIcons.chevronRight(),
                contentDescription = "Open ${folder.title}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SettingsFolderDetailScreen(
    folder: SettingsFolderId,
    settings: AppSettings,
    hasReadPermission: Boolean,
    hasWritePermission: Boolean,
    hasFullStorageAccess: Boolean,
    dotFolderDocCount: Int,
    countsByType: Map<DocType, Int>,
    cacheSizeBytes: Long,
    onSetUseMaterialUi: (Boolean) -> Unit,
    onSetUseMaterialIcons: (Boolean) -> Unit,
    onSetUsePillTopBar: (Boolean) -> Unit,
    onSetUseColorfulTopBar: (Boolean) -> Unit,
    onSetAnimationsEnabled: (Boolean) -> Unit,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetDocTypeVisible: (DocType, Boolean) -> Unit,
    onSetScanDotFolders: (Boolean) -> Unit,
    onSetAutoHideReaderUi: (Boolean) -> Unit,
    onSetAutoCleanRenderCache: (Boolean) -> Unit,
    onSetPdfPageViewMode: (PageViewMode) -> Unit,
    onSetPdfViewOrientation: (DocumentViewOrientation) -> Unit,
    onSetPdfInvertInDarkMode: (Boolean) -> Unit,
    onSetPdfDoubleTapZoom: (Float) -> Unit,
    onSetPdfRenderQuality: (PdfRenderQuality) -> Unit,
    onSetPdfRememberLastPage: (Boolean) -> Unit,
    onSetPdfKeepScreenOn: (Boolean) -> Unit,
    onSetDocxRenderFormat: (OfficeRenderFormat) -> Unit,
    onSetDocxPageViewMode: (PageViewMode) -> Unit,
    onSetDocxViewOrientation: (DocumentViewOrientation) -> Unit,
    onSetDocxFontSizeSp: (Float) -> Unit,
    onSetDocxLineSpacing: (Float) -> Unit,
    onSetDocxJustifyText: (Boolean) -> Unit,
    onSetDocxDarkPaperInDarkMode: (Boolean) -> Unit,
    onSetXlsxRenderFormat: (OfficeRenderFormat) -> Unit,
    onSetXlsxPageViewMode: (PageViewMode) -> Unit,
    onSetXlsxViewOrientation: (DocumentViewOrientation) -> Unit,
    onSetShowExcelGridlines: (Boolean) -> Unit,
    onSetXlsxFontSizeSp: (Float) -> Unit,
    onSetXlsxWrapCellText: (Boolean) -> Unit,
    onSetXlsxHighlightHeaderRow: (Boolean) -> Unit,
    onSetXlsxAlternateRowShading: (Boolean) -> Unit,
    onSetPptRenderFormat: (OfficeRenderFormat) -> Unit,
    onSetPptPageViewMode: (PageViewMode) -> Unit,
    onSetPptViewOrientation: (DocumentViewOrientation) -> Unit,
    onSetShowPptSpeakerNotes: (Boolean) -> Unit,
    onSetPptFontSizeSp: (Float) -> Unit,
    onSetPptShowSlideNumbers: (Boolean) -> Unit,
    onSetPptKeepScreenOn: (Boolean) -> Unit,
    onSetTextRenderFormat: (OfficeRenderFormat) -> Unit,
    onSetTextPageViewMode: (PageViewMode) -> Unit,
    onSetTextViewOrientation: (DocumentViewOrientation) -> Unit,
    onSetShowLineNumbers: (Boolean) -> Unit,
    onSetTextWordWrap: (Boolean) -> Unit,
    onSetTextMonospace: (Boolean) -> Unit,
    onSetTextFontSizeSp: (Float) -> Unit,
    onSetTextTabSize: (Int) -> Unit,
    onSetTextLineSpacing: (Float) -> Unit,
    onSetTextLinesPerPage: (Int) -> Unit,
    onRequestStorageAccess: () -> Unit,
    onPickCustomFolder: () -> Unit,
    onRemoveCustomFolder: (String) -> Unit,
    onImportFile: () -> Unit,
    onRescanNow: () -> Unit,
    onClearCache: () -> Unit
) {
    val materialUi = LocalMaterialUiEnabled.current
    val cardBg = if (materialUi) {
        MaterialTheme.colorScheme.surfaceContainerLow
    } else {
        MaterialTheme.colorScheme.surface
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("${folder.testTag}_detail"),
        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item(key = "folder_content_${folder.name}") {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = cardBg,
                tonalElevation = if (materialUi) 1.dp else 0.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 700.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    when (folder) {
                        SettingsFolderId.PDF -> {
                            OptionChipsFlowRow(
                                title = "PDF Page Layout",
                                options = PageViewMode.entries,
                                selected = settings.pdfPageViewMode,
                                labelFor = { it.label.removeSuffix(" View") },
                                onSelect = onSetPdfPageViewMode,
                                tagPrefix = "pdf_view_mode"
                            )
                            HorizontalDivider()
                            OptionChipsFlowRow(
                                title = "Document View",
                                options = DocumentViewOrientation.entries,
                                selected = settings.pdfViewOrientation,
                                labelFor = { it.label },
                                onSelect = onSetPdfViewOrientation,
                                tagPrefix = "pdf_orient"
                            )
                            HorizontalDivider()
                            OptionChipsFlowRow(
                                title = "Render Quality",
                                options = PdfRenderQuality.entries,
                                selected = settings.pdfRenderQuality,
                                labelFor = { it.label },
                                onSelect = onSetPdfRenderQuality,
                                tagPrefix = "pdf_quality"
                            )
                            HorizontalDivider()
                            OptionChipsFlowRow(
                                title = "Double-Tap Zoom Level",
                                options = listOf(1.5f, 2f, 3f),
                                selected = when {
                                    settings.pdfDoubleTapZoom < 1.75f -> 1.5f
                                    settings.pdfDoubleTapZoom >= 2.5f -> 3f
                                    else -> 2f
                                },
                                labelFor = {
                                    if (it == 1.5f) "1.5x Zoom" else "${it.roundToInt()}x Zoom"
                                },
                                onSelect = onSetPdfDoubleTapZoom,
                                tagPrefix = "pdf_zoom"
                            )
                            HorizontalDivider()
                            SettingsSwitchRow(
                                title = "Night Filter in Dark Mode",
                                subtitle = "Invert bright white PDF pages for comfortable night reading",
                                checked = settings.pdfInvertInDarkMode,
                                onCheckedChange = onSetPdfInvertInDarkMode,
                                modifier = Modifier.testTag("toggle_pdf_dark_invert")
                            )
                            HorizontalDivider()
                            SettingsSwitchRow(
                                title = "Remember Last Page",
                                subtitle = "Reopen each PDF at the page where you left off",
                                checked = settings.pdfRememberLastPage,
                                onCheckedChange = onSetPdfRememberLastPage,
                                modifier = Modifier.testTag("toggle_pdf_remember_last_page")
                            )
                            HorizontalDivider()
                            SettingsSwitchRow(
                                title = "Keep Screen On",
                                subtitle = "Prevent the display from sleeping while reading PDFs",
                                checked = settings.pdfKeepScreenOn,
                                onCheckedChange = onSetPdfKeepScreenOn,
                                modifier = Modifier.testTag("toggle_pdf_keep_screen_on")
                            )
                        }

                        SettingsFolderId.DOCX -> {
                            OptionChipsFlowRow(
                                title = "Show DOCX As",
                                options = OfficeRenderFormat.entries,
                                selected = settings.docxRenderFormat,
                                labelFor = { it.label },
                                onSelect = onSetDocxRenderFormat,
                                tagPrefix = "docx_format"
                            )
                            HorizontalDivider()
                            OptionChipsFlowRow(
                                title = "DOCX Page Layout",
                                options = PageViewMode.entries,
                                selected = settings.docxPageViewMode,
                                labelFor = { it.label.removeSuffix(" View") },
                                onSelect = onSetDocxPageViewMode,
                                tagPrefix = "docx_view_mode"
                            )
                            HorizontalDivider()
                            OptionChipsFlowRow(
                                title = "Document View",
                                options = DocumentViewOrientation.entries,
                                selected = settings.docxViewOrientation,
                                labelFor = { it.label },
                                onSelect = onSetDocxViewOrientation,
                                tagPrefix = "docx_orient"
                            )
                            HorizontalDivider()
                            FontSizeSliderRow(
                                title = "DOCX Text Size",
                                valueSp = settings.docxFontSizeSp,
                                valueRange = 11f..24f,
                                onValueChange = onSetDocxFontSizeSp
                            )
                            HorizontalDivider()
                            OptionChipsFlowRow(
                                title = "Line Spacing",
                                options = listOf(1.15f, 1.4f, 1.75f),
                                selected = when {
                                    settings.docxLineSpacing < 1.28f -> 1.15f
                                    settings.docxLineSpacing > 1.58f -> 1.75f
                                    else -> 1.4f
                                },
                                labelFor = { spacing ->
                                    when {
                                        spacing < 1.28f -> "Compact (1.15x)"
                                        spacing > 1.58f -> "Relaxed (1.75x)"
                                        else -> "Normal (1.4x)"
                                    }
                                },
                                onSelect = onSetDocxLineSpacing,
                                tagPrefix = "docx_line_spacing"
                            )
                            HorizontalDivider()
                            SettingsSwitchRow(
                                title = "Justify Body Text",
                                subtitle = "Align body paragraphs cleanly along both page margins",
                                checked = settings.docxJustifyText,
                                onCheckedChange = onSetDocxJustifyText,
                                modifier = Modifier.testTag("toggle_docx_justify")
                            )
                            HorizontalDivider()
                            SettingsSwitchRow(
                                title = "Dark Paper in Dark Mode",
                                subtitle = "Use a dark reading surface for Word documents at night",
                                checked = settings.docxDarkPaperInDarkMode,
                                onCheckedChange = onSetDocxDarkPaperInDarkMode,
                                modifier = Modifier.testTag("toggle_docx_dark_paper")
                            )
                        }

                        SettingsFolderId.XLSX -> {
                            OptionChipsFlowRow(
                                title = "Show XLSX As",
                                options = OfficeRenderFormat.entries,
                                selected = settings.xlsxRenderFormat,
                                labelFor = { it.label },
                                onSelect = onSetXlsxRenderFormat,
                                tagPrefix = "xlsx_format"
                            )
                            HorizontalDivider()
                            OptionChipsFlowRow(
                                title = "XLSX Page Layout",
                                options = PageViewMode.entries,
                                selected = settings.xlsxPageViewMode,
                                labelFor = { it.label.removeSuffix(" View") },
                                onSelect = onSetXlsxPageViewMode,
                                tagPrefix = "xlsx_view_mode"
                            )
                            HorizontalDivider()
                            OptionChipsFlowRow(
                                title = "Document View",
                                options = DocumentViewOrientation.entries,
                                selected = settings.xlsxViewOrientation,
                                labelFor = { it.label },
                                onSelect = onSetXlsxViewOrientation,
                                tagPrefix = "xlsx_orient"
                            )
                            HorizontalDivider()
                            SettingsSwitchRow(
                                title = "Gridlines & Headers",
                                subtitle = "Show column letters (A, B, C), row numbers, and cell borders",
                                checked = settings.showExcelGridlines,
                                onCheckedChange = onSetShowExcelGridlines,
                                modifier = Modifier.testTag("toggle_xlsx_gridlines")
                            )
                            HorizontalDivider()
                            SettingsSwitchRow(
                                title = "Wrap Long Cell Text",
                                subtitle = "Wrap long values across lines instead of clipping to one line",
                                checked = settings.xlsxWrapCellText,
                                onCheckedChange = onSetXlsxWrapCellText,
                                modifier = Modifier.testTag("toggle_xlsx_wrap_text")
                            )
                            HorizontalDivider()
                            SettingsSwitchRow(
                                title = "Highlight Header Row",
                                subtitle = "Emphasize table header rows with bold typography and tint",
                                checked = settings.xlsxHighlightHeaderRow,
                                onCheckedChange = onSetXlsxHighlightHeaderRow,
                                modifier = Modifier.testTag("toggle_xlsx_highlight_header")
                            )
                            HorizontalDivider()
                            SettingsSwitchRow(
                                title = "Alternating Row Shading",
                                subtitle = "Shade every second row lightly for easier horizontal scanning",
                                checked = settings.xlsxAlternateRowShading,
                                onCheckedChange = onSetXlsxAlternateRowShading,
                                modifier = Modifier.testTag("toggle_xlsx_alternate_rows")
                            )
                            HorizontalDivider()
                            FontSizeSliderRow(
                                title = "XLSX Cell Text Size",
                                valueSp = settings.xlsxFontSizeSp,
                                valueRange = 11f..22f,
                                onValueChange = onSetXlsxFontSizeSp
                            )
                        }

                        SettingsFolderId.PPT -> {
                            OptionChipsFlowRow(
                                title = "Show PPT As",
                                options = OfficeRenderFormat.entries,
                                selected = settings.pptRenderFormat,
                                labelFor = { it.label },
                                onSelect = onSetPptRenderFormat,
                                tagPrefix = "ppt_format"
                            )
                            HorizontalDivider()
                            OptionChipsFlowRow(
                                title = "PPT Page Layout",
                                options = PageViewMode.entries,
                                selected = settings.pptPageViewMode,
                                labelFor = { it.label.removeSuffix(" View") },
                                onSelect = onSetPptPageViewMode,
                                tagPrefix = "ppt_view_mode"
                            )
                            HorizontalDivider()
                            OptionChipsFlowRow(
                                title = "Document View",
                                options = DocumentViewOrientation.entries,
                                selected = settings.pptViewOrientation,
                                labelFor = { it.label },
                                onSelect = onSetPptViewOrientation,
                                tagPrefix = "ppt_orient"
                            )
                            HorizontalDivider()
                            SettingsSwitchRow(
                                title = "Show Speaker Notes",
                                subtitle = "Include slide presenter notes in PDF and Original slide view",
                                checked = settings.showPptSpeakerNotes,
                                onCheckedChange = onSetShowPptSpeakerNotes,
                                modifier = Modifier.testTag("toggle_ppt_notes")
                            )
                            HorizontalDivider()
                            SettingsSwitchRow(
                                title = "Show Slide Numbers",
                                subtitle = "Display slide number badges on each presentation card",
                                checked = settings.pptShowSlideNumbers,
                                onCheckedChange = onSetPptShowSlideNumbers,
                                modifier = Modifier.testTag("toggle_ppt_slide_numbers")
                            )
                            HorizontalDivider()
                            SettingsSwitchRow(
                                title = "Keep Screen On",
                                subtitle = "Keep display awake during presentation slide viewing",
                                checked = settings.pptKeepScreenOn,
                                onCheckedChange = onSetPptKeepScreenOn,
                                modifier = Modifier.testTag("toggle_ppt_keep_screen_on")
                            )
                            HorizontalDivider()
                            FontSizeSliderRow(
                                title = "Slide Text Size",
                                valueSp = settings.pptFontSizeSp,
                                valueRange = 12f..22f,
                                onValueChange = onSetPptFontSizeSp
                            )
                        }

                        SettingsFolderId.TEXT -> {
                            OptionChipsFlowRow(
                                title = "Show TEXT As",
                                options = OfficeRenderFormat.entries,
                                selected = settings.textRenderFormat,
                                labelFor = { it.label },
                                onSelect = onSetTextRenderFormat,
                                tagPrefix = "text_format"
                            )
                            HorizontalDivider()
                            OptionChipsFlowRow(
                                title = "TEXT Page Layout",
                                options = PageViewMode.entries,
                                selected = settings.textPageViewMode,
                                labelFor = { it.label.removeSuffix(" View") },
                                onSelect = onSetTextPageViewMode,
                                tagPrefix = "text_view_mode"
                            )
                            HorizontalDivider()
                            OptionChipsFlowRow(
                                title = "Document View",
                                options = DocumentViewOrientation.entries,
                                selected = settings.textViewOrientation,
                                labelFor = { it.label },
                                onSelect = onSetTextViewOrientation,
                                tagPrefix = "text_orient"
                            )
                            HorizontalDivider()
                            SettingsSwitchRow(
                                title = "Show Line Numbers",
                                subtitle = "Display line numbers in TEXT viewer",
                                checked = settings.showLineNumbers,
                                onCheckedChange = onSetShowLineNumbers,
                                modifier = Modifier.testTag("toggle_text_line_numbers")
                            )
                            HorizontalDivider()
                            SettingsSwitchRow(
                                title = "Word Wrap",
                                subtitle = "Wrap long lines automatically instead of horizontal scrolling",
                                checked = settings.textWordWrap,
                                onCheckedChange = onSetTextWordWrap,
                                modifier = Modifier.testTag("toggle_text_word_wrap")
                            )
                            HorizontalDivider()
                            SettingsSwitchRow(
                                title = "Monospace Font",
                                subtitle = "Use fixed-width JetBrains Mono typeface for code and logs",
                                checked = settings.textMonospace,
                                onCheckedChange = onSetTextMonospace,
                                modifier = Modifier.testTag("toggle_text_monospace")
                            )
                            HorizontalDivider()
                            FontSizeSliderRow(
                                title = "TEXT Font Size",
                                valueSp = settings.textFontSizeSp,
                                valueRange = 11f..24f,
                                onValueChange = onSetTextFontSizeSp
                            )
                            HorizontalDivider()
                            OptionChipsFlowRow(
                                title = "Tab Indent Width",
                                options = listOf(2, 4, 8),
                                selected = when {
                                    settings.textTabSize <= 2 -> 2
                                    settings.textTabSize >= 6 -> 8
                                    else -> 4
                                },
                                labelFor = { "$it spaces" },
                                onSelect = onSetTextTabSize,
                                tagPrefix = "text_tab_size"
                            )
                            HorizontalDivider()
                            OptionChipsFlowRow(
                                title = "Line Spacing",
                                options = listOf(1.2f, 1.45f, 1.75f),
                                selected = when {
                                    settings.textLineSpacing < 1.33f -> 1.2f
                                    settings.textLineSpacing > 1.6f -> 1.75f
                                    else -> 1.45f
                                },
                                labelFor = { spacing ->
                                    when {
                                        spacing < 1.33f -> "Tight (1.2x)"
                                        spacing > 1.6f -> "Wide (1.75x)"
                                        else -> "Normal (1.45x)"
                                    }
                                },
                                onSelect = onSetTextLineSpacing,
                                tagPrefix = "text_line_spacing"
                            )
                            HorizontalDivider()
                            OptionChipsFlowRow(
                                title = "Lines Per Page",
                                options = listOf(28, 42, 60),
                                selected = when {
                                    settings.textLinesPerPage <= 35 -> 28
                                    settings.textLinesPerPage >= 51 -> 60
                                    else -> 42
                                },
                                labelFor = { "$it lines" },
                                onSelect = onSetTextLinesPerPage,
                                tagPrefix = "text_lines_per_page"
                            )
                        }

                        SettingsFolderId.DOC_VISIBILITY -> {
                            Text(
                                text = "Hiding a pill only removes it from the home screen. Opening files from a file manager or other apps and all reader features stay enabled.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            HorizontalDivider()
                            DocType.entries.forEachIndexed { index, type ->
                                if (index > 0) HorizontalDivider()
                                val isShown = type in settings.visibleDocTypes
                                val foundCount = countsByType[type] ?: 0
                                DocTypeVisibilityRow(
                                    type = type,
                                    foundCount = foundCount,
                                    checked = isShown,
                                    onCheckedChange = { onSetDocTypeVisible(type, it) }
                                )
                            }
                        }

                        SettingsFolderId.APPEARANCE -> {
                            SettingsSwitchRow(
                                title = "Material UI",
                                subtitle = "Use Material Design 3 dynamic colors and tonal surfaces",
                                checked = settings.useMaterialUi,
                                onCheckedChange = onSetUseMaterialUi,
                                modifier = Modifier.testTag("toggle_material_ui")
                            )
                            HorizontalDivider()
                            SettingsSwitchRow(
                                title = "Material icons",
                                subtitle = "Use rounded Material Design icons across bars, pills, cards, and menus",
                                checked = settings.useMaterialIcons,
                                onCheckedChange = onSetUseMaterialIcons,
                                modifier = Modifier.testTag("toggle_material_icons")
                            )
                            HorizontalDivider()
                            SettingsSwitchRow(
                                title = "Pill topbar",
                                subtitle = "Use pill-shaped topbar across home, reader screen, settings, and selection menu",
                                checked = settings.usePillTopBar,
                                onCheckedChange = onSetUsePillTopBar,
                                modifier = Modifier.testTag("toggle_pill_topbar")
                            )
                            HorizontalDivider()
                            SettingsSwitchRow(
                                title = "Colourfull Topbar",
                                subtitle = "Use dynamic color on topbar, or turn off for default dark/light color",
                                checked = settings.useColorfulTopBar,
                                onCheckedChange = onSetUseColorfulTopBar,
                                modifier = Modifier.testTag("toggle_colorful_topbar")
                            )
                            HorizontalDivider()
                            SettingsSwitchRow(
                                title = "Animation",
                                subtitle = "Enable smooth tabs, pages, and scrolling plus bouncy icons, buttons, pills, and menus",
                                checked = settings.animationsEnabled,
                                onCheckedChange = onSetAnimationsEnabled,
                                modifier = Modifier.testTag("toggle_animations")
                            )
                            HorizontalDivider()
                            OptionChipsFlowRow(
                                title = "Theme",
                                options = ThemeMode.entries,
                                selected = settings.themeMode,
                                labelFor = { it.label.removeSuffix(" Mode") },
                                onSelect = onSetThemeMode,
                                tagPrefix = "theme_mode"
                            )
                            HorizontalDivider()
                            SettingsSwitchRow(
                                title = "Auto-hide reader UI",
                                subtitle = "Hide top bar & page pill after 3s; tap screen to show or hide",
                                checked = settings.autoHideReaderUi,
                                onCheckedChange = onSetAutoHideReaderUi,
                                modifier = Modifier.testTag("toggle_auto_hide_reader_ui")
                            )
                        }

                        SettingsFolderId.STORAGE -> {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "All Files Offline Access",
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    if (!hasFullStorageAccess) {
                                        val grantInteraction = androidx.compose.runtime.remember { MutableInteractionSource() }
                                        Button(
                                            onClick = onRequestStorageAccess,
                                            interactionSource = grantInteraction,
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                            modifier = Modifier
                                                .bouncyPressScale(grantInteraction, pressedScale = 0.92f)
                                                .testTag("settings_grant_storage_button")
                                        ) {
                                            Text("Grant")
                                        }
                                    }
                                }
                                PermissionStatusRow(
                                    title = "Read Storage Access",
                                    subtitle = if (hasReadPermission) {
                                        "Granted — offline scan can read PDF, DOC, EXCEL, PPT & TEXT files"
                                    } else {
                                        "Tap Grant to allow reading documents across device storage"
                                    },
                                    granted = hasReadPermission,
                                    modifier = Modifier.testTag("settings_read_permission_status")
                                )
                                PermissionStatusRow(
                                    title = "Write Storage Access (Rename & Delete)",
                                    subtitle = if (hasWritePermission) {
                                        "Granted — rename & delete files directly on storage"
                                    } else {
                                        "Tap Grant to enable renaming & deleting documents"
                                    },
                                    granted = hasWritePermission,
                                    modifier = Modifier.testTag("settings_write_permission_status")
                                )
                            }
                            HorizontalDivider()
                            SettingsSwitchRow(
                                title = "Scan hidden folders",
                                subtitle = if (settings.scanDotFolders) {
                                    "Scanning hidden folders ($dotFolderDocCount found)"
                                } else {
                                    "Hidden folders (starting with .) are skipped"
                                },
                                checked = settings.scanDotFolders,
                                onCheckedChange = onSetScanDotFolders,
                                modifier = Modifier.testTag("toggle_show_hidden_folder")
                            )
                            HorizontalDivider()
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(text = "Offline Document Scan", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = if (settings.customFolderUris.isNotEmpty()) {
                                            "${settings.customFolderUris.size} linked folder(s) active offline"
                                        } else {
                                            "Rescan device MediaStore, imported files & linked folders"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                val rescanInteraction = androidx.compose.runtime.remember { MutableInteractionSource() }
                                OutlinedButton(
                                    onClick = onRescanNow,
                                    interactionSource = rescanInteraction,
                                    modifier = Modifier
                                        .bouncyPressScale(rescanInteraction, pressedScale = 0.92f)
                                        .testTag("settings_rescan_button")
                                ) {
                                    Icon(AppIcons.refresh(), contentDescription = null, modifier = Modifier.size(AppIcons.scaledSize(16.dp)))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Rescan")
                                }
                            }
                            HorizontalDivider()
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val addFolderInteraction = androidx.compose.runtime.remember { MutableInteractionSource() }
                                OutlinedButton(
                                    onClick = onPickCustomFolder,
                                    interactionSource = addFolderInteraction,
                                    modifier = Modifier
                                        .weight(1f)
                                        .bouncyPressScale(addFolderInteraction, pressedScale = 0.92f)
                                ) {
                                    Icon(AppIcons.createNewFolder(), contentDescription = null, modifier = Modifier.size(AppIcons.scaledSize(16.dp)))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Add Folder")
                                }
                                val importInteraction = androidx.compose.runtime.remember { MutableInteractionSource() }
                                OutlinedButton(
                                    onClick = onImportFile,
                                    interactionSource = importInteraction,
                                    modifier = Modifier
                                        .weight(1f)
                                        .bouncyPressScale(importInteraction, pressedScale = 0.92f)
                                ) {
                                    Icon(AppIcons.fileOpen(), contentDescription = null, modifier = Modifier.size(AppIcons.scaledSize(16.dp)))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Import File")
                                }
                            }
                            if (settings.customFolderUris.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = "Linked Folders",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    settings.customFolderUris.forEach { uriStr ->
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = MaterialTheme.colorScheme.surfaceVariant
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(AppIcons.folder(), contentDescription = null, modifier = Modifier.size(AppIcons.scaledSize(16.dp)))
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(
                                                    text = uriStr.substringAfterLast("%3A").ifBlank { uriStr },
                                                    style = MaterialTheme.typography.bodySmall,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                IconButton(
                                                    onClick = { onRemoveCustomFolder(uriStr) },
                                                    modifier = Modifier.size(32.dp)
                                                ) {
                                                    Icon(
                                                        AppIcons.delete(),
                                                        contentDescription = "Remove folder",
                                                        modifier = Modifier.size(AppIcons.scaledSize(18.dp))
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        SettingsFolderId.CACHE -> {
                            SettingsSwitchRow(
                                title = "Auto-delete unnecessary cache",
                                subtitle = "Use compact lossless fast-open cache and automatically prune orphaned, expired & oversized files",
                                checked = settings.autoCleanRenderCache,
                                onCheckedChange = onSetAutoCleanRenderCache
                            )
                            HorizontalDivider()
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(text = "Temporary Cache", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = formatFileSize(cacheSizeBytes),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                val clearInteraction = androidx.compose.runtime.remember { MutableInteractionSource() }
                                OutlinedButton(
                                    onClick = onClearCache,
                                    interactionSource = clearInteraction,
                                    modifier = Modifier.bouncyPressScale(clearInteraction, pressedScale = 0.92f)
                                ) { Text("Clear") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FontSizeSliderRow(
    title: String,
    valueSp: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = "${valueSp.roundToInt()} sp",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = valueSp,
            onValueChange = onValueChange,
            valueRange = valueRange
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> OptionChipsFlowRow(
    title: String,
    options: List<T>,
    selected: T,
    labelFor: (T) -> String,
    onSelect: (T) -> Unit,
    tagPrefix: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text = title, style = MaterialTheme.typography.titleSmall)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            options.forEachIndexed { idx, option ->
                val chipInteraction = androidx.compose.runtime.remember { MutableInteractionSource() }
                val isSelected = selected == option
                FilterChip(
                    selected = isSelected,
                    onClick = { onSelect(option) },
                    interactionSource = chipInteraction,
                    label = { Text(labelFor(option)) },
                    modifier = Modifier
                        .bouncyPressScale(
                            interactionSource = chipInteraction,
                            pressedScale = 0.90f,
                            selected = isSelected,
                            selectedScale = 1.03f,
                            dampingRatio = AppMotionPolicy.BOUNCY_DAMPING_RATIO
                        )
                        .testTag("${tagPrefix}_$idx")
                )
            }
        }
    }
}

@Composable
private fun DocTypeVisibilityRow(
    type: DocType,
    foundCount: Int,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val animationsEnabled = LocalAnimationsEnabled.current
    val extPreview = if (type == DocType.TEXT) {
        ".txt only"
    } else {
        type.extensions.take(3).joinToString(", ") { ".$it" }
    }
    val countLabel = if (foundCount == 1) "1 file" else "$foundCount files"
    val badgeBg by animateColorAsState(
        targetValue = type.pillColor.copy(alpha = if (checked) 0.16f else 0.08f),
        animationSpec = AppMotionPolicy.smoothSpring(animationsEnabled),
        label = "docTypeRowBg"
    )
    val iconTint by animateColorAsState(
        targetValue = if (checked) type.pillColor else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = AppMotionPolicy.smoothSpring(animationsEnabled),
        label = "docTypeRowTint"
    )
    val rowInteraction = androidx.compose.runtime.remember { MutableInteractionSource() }
    val iconScale = AppMotion.rememberBouncyScale(
        pressed = false,
        selected = checked,
        selectedScale = 1.06f,
        dampingRatio = AppMotionPolicy.BOUNCY_DAMPING_RATIO,
        label = "docTypeRowScale"
    )

    Row(
        modifier = Modifier
            .bouncyPressScale(rowInteraction, pressedScale = 0.96f)
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(
                interactionSource = rowInteraction,
                indication = androidx.compose.material3.ripple(),
                onClick = { onCheckedChange(!checked) }
            )
            .padding(vertical = 4.dp)
            .testTag("toggle_visibility_${type.name.lowercase()}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = badgeBg,
            modifier = Modifier
                .size(36.dp)
                .graphicsLayer {
                    scaleX = iconScale
                    scaleY = iconScale
                }
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = docTypeIcon(type),
                    contentDescription = type.label,
                    tint = iconTint,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "${type.label} Pill",
                style = MaterialTheme.typography.titleSmall
            )
            Text(
                text = buildString {
                    append(extPreview)
                    append(" • ")
                    append(countLabel)
                    if (!checked) append(" • Hidden on Home")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun PermissionStatusRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    modifier: Modifier = Modifier
) {
    val badgeBg = if (granted) {
        ExcelPillColor.copy(alpha = 0.14f)
    } else {
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
    }
    val badgeTextColor = if (granted) {
        ExcelPillColor
    } else {
        MaterialTheme.colorScheme.onErrorContainer
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Surface(
                shape = RoundedCornerShape(50),
                color = badgeBg
            ) {
                Text(
                    text = if (granted) "Granted" else "Required",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = badgeTextColor,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
    }
}
