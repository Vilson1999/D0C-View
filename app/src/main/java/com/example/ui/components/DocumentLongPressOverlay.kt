package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.ui.theme.AppMotionPolicy
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalAnimationsEnabled
import kotlin.math.roundToInt

/**
 * Tracks currently visible text blocks/cells/lines in Original (ORG) views by their window bounds
 * so a long-press at any coordinate resolves the exact item underneath without interfering with
 * scroll, pinch-zoom, tap, or double-tap gestures.
 */
@Stable
class DocumentHitTargetRegistry {
    data class Entry(
        val key: String,
        val label: String,
        val text: String,
        val boundsInWindow: Rect
    )

    private val entries = LinkedHashMap<String, Entry>()

    fun register(key: String, label: String, text: String, boundsInWindow: Rect) {
        if (text.isBlank()) {
            entries.remove(key)
            return
        }
        entries[key] = Entry(key = key, label = label, text = text, boundsInWindow = boundsInWindow)
    }

    fun unregister(key: String) {
        entries.remove(key)
    }

    fun findTargetAt(windowOffset: Offset): Entry? {
        var best: Entry? = null
        var bestArea = Float.MAX_VALUE
        for (entry in entries.values) {
            val rect = entry.boundsInWindow
            if (rect.width > 0f && rect.height > 0f && rect.contains(windowOffset)) {
                val area = rect.width * rect.height
                if (area < bestArea) {
                    best = entry
                    bestArea = area
                }
            }
        }
        return best
    }

    fun clear() {
        entries.clear()
    }
}

fun Modifier.documentSelectableTarget(
    registry: DocumentHitTargetRegistry?,
    key: String,
    label: String,
    text: String
): Modifier {
    if (registry == null || text.isBlank()) return this
    return composed {
        DisposableEffect(registry, key) {
            onDispose { registry.unregister(key) }
        }
        this.onGloballyPositioned { coords ->
            if (coords.isAttached) {
                registry.register(
                    key = key,
                    label = label,
                    text = text,
                    boundsInWindow = coords.boundsInWindow()
                )
            }
        }
    }
}

@Immutable
data class DocumentLongPressContext(
    val pressWindowOffset: Offset,
    val formatBadge: String,
    val unitLabel: String,
    val hitTargetLabel: String? = null,
    val hitTargetText: String? = null,
    val pageText: String = "",
    val isLoadingPageText: Boolean = false,
    val pageIndex: Int = 0
)

enum class TextSelectionScope {
    CURRENT_PAGE,
    FULL_DOCUMENT
}

object DocumentClipboardHelper {
    fun copyText(context: Context, label: String, text: String): Boolean {
        if (text.isEmpty()) return false
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return false
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        return true
    }

    fun shareText(context: Context, subject: String, text: String) {
        if (text.isBlank()) return
        val bounded = if (text.length > 250_000) {
            text.substring(0, 250_000) + "\n…"
        } else {
            text
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, bounded)
        }
        val chooser = Intent.createChooser(intent, context.getString(R.string.action_share_text))
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }
}

@Composable
fun DocumentLongPressContextMenu(
    visible: Boolean,
    menuContext: DocumentLongPressContext?,
    accentColor: Color,
    pageViewToggleLabel: String,
    formatToggleLabel: String?,
    onDismiss: () -> Unit,
    onCopyPrimary: () -> Unit,
    onCopyPage: () -> Unit,
    onSelectText: () -> Unit,
    onSelectAll: () -> Unit,
    onCopyAll: () -> Unit,
    onShareText: () -> Unit,
    onTogglePageViewMode: () -> Unit,
    onToggleFormat: (() -> Unit)?
) {
    if (!visible || menuContext == null) return
    val animationsEnabled = LocalAnimationsEnabled.current
    var overlayCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    BackHandler(onBack = onDismiss)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .onGloballyPositioned { overlayCoords = it }
            .background(Color.Black.copy(alpha = 0.20f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
            .testTag("viewer_long_press_backdrop")
    ) {
        val density = LocalDensity.current
        val maxW = constraints.maxWidth
        val maxH = constraints.maxHeight
        val marginPx = with(density) { 12.dp.roundToPx() }
        val menuWidthPx = with(density) { 268.dp.roundToPx() }.coerceAtMost((maxW - marginPx * 2).coerceAtLeast(180))
        val estimatedMenuHeightPx = with(density) { 320.dp.roundToPx() }

        val localPress = remember(menuContext.pressWindowOffset, overlayCoords) {
            val coords = overlayCoords
            if (coords != null && coords.isAttached) {
                coords.windowToLocal(menuContext.pressWindowOffset)
            } else {
                menuContext.pressWindowOffset
            }
        }

        val anchorX = (localPress.x.roundToInt() - menuWidthPx / 2)
            .coerceIn(marginPx, (maxW - menuWidthPx - marginPx).coerceAtLeast(marginPx))
        val placeBelow = localPress.y.roundToInt() + estimatedMenuHeightPx <= maxH - marginPx
        val anchorY = if (placeBelow) {
            (localPress.y.roundToInt() + with(density) { 10.dp.roundToPx() })
                .coerceIn(marginPx, (maxH - marginPx).coerceAtLeast(marginPx))
        } else {
            (localPress.y.roundToInt() - estimatedMenuHeightPx)
                .coerceIn(marginPx, (maxH - marginPx).coerceAtLeast(marginPx))
        }

        val primaryText = menuContext.hitTargetText?.takeIf { it.isNotBlank() } ?: menuContext.pageText
        val hasPrimaryText = primaryText.isNotBlank()
        val hasPageText = menuContext.pageText.isNotBlank()
        val showSeparateCopyPage = !menuContext.hitTargetText.isNullOrBlank() &&
            hasPageText &&
            menuContext.pageText.trim() != menuContext.hitTargetText.trim()

        val primaryCopyLabel = when (menuContext.hitTargetLabel) {
            "Cell" -> "Copy cell"
            "Line" -> "Copy line"
            "Paragraph", "Table", "Chart" -> "Copy ${menuContext.hitTargetLabel.lowercase()}"
            else -> stringResource(R.string.action_copy)
        }

        val headerBadge = if (!menuContext.hitTargetLabel.isNullOrBlank()) {
            "${menuContext.hitTargetLabel} • ${menuContext.unitLabel} • ${menuContext.formatBadge}"
        } else {
            "${menuContext.unitLabel} • ${menuContext.formatBadge}"
        }
        val previewSnippet = when {
            menuContext.isLoadingPageText -> "Reading text…"
            hasPrimaryText -> primaryText.replace(Regex("""\s+"""), " ").trim()
            else -> stringResource(R.string.no_selectable_text)
        }

        AnimatedVisibility(
            visible = true,
            enter = if (animationsEnabled) {
                scaleIn(
                    initialScale = 0.86f,
                    transformOrigin = TransformOrigin(0.5f, if (placeBelow) 0f else 1f),
                    animationSpec = spring(
                        dampingRatio = AppMotionPolicy.GENTLE_BOUNCY_DAMPING_RATIO,
                        stiffness = Spring.StiffnessMedium
                    )
                ) + fadeIn(tween(140))
            } else {
                EnterTransition.None
            },
            exit = if (animationsEnabled) {
                scaleOut(targetScale = 0.9f, animationSpec = tween(100)) + fadeOut(tween(100))
            } else {
                ExitTransition.None
            },
            modifier = Modifier
                .offset { IntOffset(anchorX, anchorY) }
                .width(with(density) { menuWidthPx.toDp() })
                .heightIn(max = (maxHeight - 24.dp).coerceAtLeast(240.dp))
        ) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shadowElevation = 10.dp,
                modifier = Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
                    .testTag("viewer_long_press_menu")
            ) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 8.dp)
                ) {
                    // Context header & text snippet preview
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(accentColor)
                            )
                            Text(
                                text = headerBadge,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (menuContext.isLoadingPageText) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                            Text(
                                text = previewSnippet,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        modifier = Modifier.padding(vertical = 4.dp)
                    )

                    LongPressMenuRow(
                        icon = AppIcons.contentCopy(),
                        label = primaryCopyLabel,
                        enabled = hasPrimaryText && !menuContext.isLoadingPageText,
                        testTag = "long_press_copy",
                        onClick = onCopyPrimary
                    )

                    if (showSeparateCopyPage) {
                        LongPressMenuRow(
                            icon = AppIcons.contentCopy(),
                            label = "${stringResource(R.string.action_copy_page)} (${menuContext.unitLabel})",
                            enabled = hasPageText && !menuContext.isLoadingPageText,
                            testTag = "long_press_copy_page",
                            onClick = onCopyPage
                        )
                    }

                    LongPressMenuRow(
                        icon = AppIcons.textFields(),
                        label = stringResource(R.string.action_select_text),
                        enabled = (hasPrimaryText || hasPageText) && !menuContext.isLoadingPageText,
                        testTag = "long_press_select_text",
                        onClick = onSelectText
                    )

                    LongPressMenuRow(
                        icon = AppIcons.selectAll(),
                        label = stringResource(R.string.action_select_all),
                        enabled = !menuContext.isLoadingPageText,
                        testTag = "long_press_select_all",
                        onClick = onSelectAll
                    )

                    LongPressMenuRow(
                        icon = AppIcons.contentCopy(),
                        label = stringResource(R.string.action_copy_all),
                        enabled = !menuContext.isLoadingPageText,
                        testTag = "long_press_copy_all",
                        onClick = onCopyAll
                    )

                    LongPressMenuRow(
                        icon = AppIcons.share(),
                        label = stringResource(R.string.action_share_text),
                        enabled = hasPrimaryText && !menuContext.isLoadingPageText,
                        testTag = "long_press_share_text",
                        onClick = onShareText
                    )

                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        modifier = Modifier.padding(vertical = 4.dp)
                    )

                    LongPressMenuRow(
                        icon = AppIcons.viewCarousel(),
                        label = pageViewToggleLabel,
                        enabled = true,
                        testTag = "long_press_toggle_page_mode",
                        onClick = onTogglePageViewMode
                    )

                    if (formatToggleLabel != null && onToggleFormat != null) {
                        LongPressMenuRow(
                            icon = AppIcons.pdf(),
                            label = formatToggleLabel,
                            enabled = true,
                            testTag = "long_press_toggle_format",
                            onClick = onToggleFormat
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LongPressMenuRow(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    val contentAlpha = if (enabled) 1f else 0.42f
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag(testTag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
fun DocumentTextSelectionDialog(
    docTitle: String,
    pageText: String,
    fullDocumentText: String?,
    isLoadingFullText: Boolean,
    initialScope: TextSelectionScope,
    selectAllOnStart: Boolean,
    useMonospace: Boolean,
    onRequestFullText: () -> Unit,
    onCopy: (String) -> Unit,
    onShare: (String) -> Unit,
    onDismiss: () -> Unit
) {
    LaunchedEffect(initialScope) {
        if (initialScope == TextSelectionScope.FULL_DOCUMENT && fullDocumentText == null) {
            onRequestFullText()
        }
    }

    val rawText = when (initialScope) {
        TextSelectionScope.CURRENT_PAGE -> pageText
        TextSelectionScope.FULL_DOCUMENT -> fullDocumentText ?: ""
    }
    val displayText = remember(rawText) {
        if (rawText.length > 200_000) {
            rawText.substring(0, 200_000) + "\n\n[Display trimmed to 200,000 characters; use Copy All for complete text]"
        } else {
            rawText
        }
    }

    var fieldValue by remember(displayText, initialScope, selectAllOnStart) {
        mutableStateOf(
            TextFieldValue(
                text = displayText,
                selection = if (selectAllOnStart && displayText.isNotEmpty()) {
                    TextRange(0, displayText.length)
                } else {
                    TextRange.Zero
                }
            )
        )
    }

    val selectedCount = (fieldValue.selection.end - fieldValue.selection.start).let { kotlin.math.abs(it) }
    val activeSelectionText = remember(fieldValue) {
        val min = minOf(fieldValue.selection.start, fieldValue.selection.end).coerceIn(0, fieldValue.text.length)
        val max = maxOf(fieldValue.selection.start, fieldValue.selection.end).coerceIn(0, fieldValue.text.length)
        if (max > min) fieldValue.text.substring(min, max) else fieldValue.text
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .imePadding()
                .padding(14.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shadowElevation = 12.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 620.dp)
                    .heightIn(min = 300.dp, max = 660.dp)
                    .testTag("viewer_text_selection_dialog")
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Top bar
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 18.dp, end = 8.dp, top = 12.dp, bottom = 8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.action_select_text),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = docTitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = when {
                                selectedCount == displayText.length && displayText.isNotEmpty() ->
                                    "All (${displayText.length})"
                                selectedCount > 0 -> "$selectedCount selected"
                                else -> "${displayText.length} chars"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(end = 4.dp)
                        )
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("selection_dialog_close")
                        ) {
                            Icon(
                                imageVector = AppIcons.close(),
                                contentDescription = stringResource(R.string.action_close_search)
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                    // Selectable text body
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    ) {
                        if (initialScope == TextSelectionScope.FULL_DOCUMENT && isLoadingFullText && fullDocumentText == null) {
                            Column(
                                modifier = Modifier.align(Alignment.Center),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator()
                                Text(
                                    text = "Extracting document text…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else if (displayText.isBlank()) {
                            Text(
                                text = stringResource(R.string.no_selectable_text),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(24.dp)
                            )
                        } else {
                            val selectionColors = TextSelectionColors(
                                handleColor = MaterialTheme.colorScheme.primary,
                                backgroundColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
                            )
                            CompositionLocalProvider(LocalTextSelectionColors provides selectionColors) {
                                BasicTextField(
                                    value = fieldValue,
                                    onValueChange = { updated ->
                                        // Keep document text immutable while allowing selection changes.
                                        fieldValue = updated.copy(text = displayText)
                                    },
                                    readOnly = true,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontFamily = if (useMonospace) JetBrainsMonoFontFamily else FontFamily.SansSerif,
                                        fontSize = 14.5f.sp,
                                        lineHeight = 22.sp
                                    ),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(16.dp)
                                        .testTag("selection_dialog_text_field")
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                    // Bottom action bar
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        TextButton(
                            enabled = displayText.isNotEmpty(),
                            onClick = {
                                fieldValue = fieldValue.copy(
                                    selection = TextRange(0, displayText.length)
                                )
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("selection_dialog_select_all")
                        ) {
                            Icon(
                                imageVector = AppIcons.selectAll(),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.action_select_all))
                        }

                        Spacer(modifier = Modifier.weight(1f))

                        OutlinedButton(
                            enabled = activeSelectionText.isNotBlank(),
                            onClick = { onShare(activeSelectionText) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("selection_dialog_share")
                        ) {
                            Icon(
                                imageVector = AppIcons.share(),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.action_share))
                        }

                        Button(
                            enabled = activeSelectionText.isNotEmpty(),
                            onClick = { onCopy(activeSelectionText) },
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("selection_dialog_copy")
                        ) {
                            Icon(
                                imageVector = AppIcons.contentCopy(),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.action_copy))
                        }
                    }
                }
            }
        }
    }
}
