package com.example.ui.components

import android.os.SystemClock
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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.example.R
import com.example.data.PageTextResult
import com.example.data.PdfDocumentSession
import com.example.data.PdfPageTextReader
import com.example.data.SpatialTextSelectionMath
import com.example.ui.theme.AppMotionPolicy
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.ui.theme.bouncyPressScale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Compact Material 3 popup menu displaying strictly (Copy, Select all) actions.
 */
@Composable
fun TextSelectionPopupMenu(
    onCopy: () -> Unit,
    onSelectAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 8.dp,
        tonalElevation = 6.dp,
        modifier = modifier.testTag("text_selection_popup_menu")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
        ) {
            PopupMenuActionButton(
                icon = {
                    Icon(
                        imageVector = AppIcons.copy(),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                },
                label = stringResource(R.string.action_copy),
                onClick = onCopy,
                modifier = Modifier.testTag("text_selection_copy_button")
            )
            VerticalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier
                    .height(22.dp)
                    .padding(horizontal = 2.dp)
            )
            PopupMenuActionButton(
                icon = {
                    Icon(
                        imageVector = AppIcons.selectAll(),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                },
                label = stringResource(R.string.action_select_all),
                onClick = onSelectAll,
                modifier = Modifier.testTag("text_selection_select_all_button")
            )
        }
    }
}

@Composable
private fun PopupMenuActionButton(
    icon: @Composable () -> Unit,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .height(48.dp)
            .bouncyPressScale(interactionSource, pressedScale = 0.90f)
            .clip(RoundedCornerShape(20.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = androidx.compose.material3.ripple(),
                onClick = onClick
            )
            .padding(horizontal = 14.dp)
    ) {
        icon()
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

/**
 * Interactive spatial selection overlay for PDF pages (text PDFs, photo PDFs, image PDFs, and
 * Office-converted PDFs). Long press activates movable start/end handles and the (Copy, Select all)
 * floating popup menu.
 */
@Composable
fun PdfPageTextSelectionLayer(
    session: PdfDocumentSession,
    pageIndex: Int,
    isReady: Boolean,
    onSelectionActiveChanged: (Boolean) -> Unit,
    onHandleDraggingChanged: (Boolean) -> Unit,
    onFeedbackMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val clipboard = LocalClipboardManager.current
    val density = LocalDensity.current
    val animationsEnabled = LocalAnimationsEnabled.current

    val readingMsg = stringResource(R.string.msg_reading_page_text)
    val noTextMsg = stringResource(R.string.msg_no_readable_text)
    val copiedMsg = stringResource(R.string.msg_copied_to_clipboard)
    val startHandleCd = stringResource(R.string.cd_selection_start_handle)
    val endHandleCd = stringResource(R.string.cd_selection_end_handle)

    var pageText by remember(session, pageIndex) {
        mutableStateOf<PageTextResult?>(session.peekCachedPageText(pageIndex))
    }
    var isScanning by remember(session, pageIndex) { mutableStateOf(false) }
    var selStart by remember(session, pageIndex) { mutableIntStateOf(-1) }
    var selEnd by remember(session, pageIndex) { mutableIntStateOf(-1) }
    var isDraggingHandle by remember(session, pageIndex) { mutableStateOf(false) }

    val hasSelection = pageText != null &&
        selStart >= 0 &&
        selEnd >= 0 &&
        !(pageText?.tokens.isNullOrEmpty())

    val currentOnSelectionActiveChanged by rememberUpdatedState(onSelectionActiveChanged)
    val currentOnHandleDraggingChanged by rememberUpdatedState(onHandleDraggingChanged)

    DisposableEffect(hasSelection, isDraggingHandle) {
        currentOnSelectionActiveChanged(hasSelection)
        currentOnHandleDraggingChanged(isDraggingHandle)
        onDispose { }
    }
    DisposableEffect(session, pageIndex) {
        onDispose {
            currentOnSelectionActiveChanged(false)
            currentOnHandleDraggingChanged(false)
        }
    }

    fun clearSelection() {
        selStart = -1
        selEnd = -1
        isDraggingHandle = false
    }

    BackHandler(enabled = hasSelection) {
        clearSelection()
    }

    val highlightColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
    val handleColor = MaterialTheme.colorScheme.primary

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val boxW = with(density) { maxWidth.toPx().coerceAtLeast(1f) }
        val boxH = with(density) { maxHeight.toPx().coerceAtLeast(1f) }

        // Long-press to start selection (+ continuous drag while finger stays down), tap outside to clear
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(session, pageIndex, isReady, boxW, boxH, hasSelection) {
                    if (!isReady) return@pointerInput
                    val touchSlop = viewConfiguration.touchSlop
                    val longPressMs = viewConfiguration.longPressTimeoutMillis

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
                        val startPos = down.position
                        var movedPastSlop = false
                        var triggeredLongPress = false

                        // Wait up to longPressTimeoutMillis while monitoring movement/up
                        val deadlineMs = down.uptimeMillis + longPressMs
                        while (true) {
                            val remaining = deadlineMs - SystemClock.uptimeMillis()
                            if (remaining <= 0L) {
                                // Long press threshold reached!
                                triggeredLongPress = true
                                break
                            }
                            val event = withTimeoutOrNull(remaining) {
                                awaitPointerEvent(PointerEventPass.Main)
                            }
                            if (event == null) {
                                triggeredLongPress = true
                                break
                            }
                            val pressedCount = event.changes.count { it.pressed }
                            if (pressedCount != 1) break
                            val ch = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (ch.isConsumed) break
                            if ((ch.position - startPos).getDistance() > touchSlop) {
                                movedPastSlop = true
                                break
                            }
                        }

                        if (!triggeredLongPress) {
                            // If a selection was active and the user performed a clean short tap, dismiss it
                            if (hasSelection && !movedPastSlop) {
                                // Wait for pointer release cleanly before clearing
                                while (true) {
                                    val ev = awaitPointerEvent(PointerEventPass.Main)
                                    val ch = ev.changes.firstOrNull { it.id == down.id }
                                    if (ev.changes.none { it.pressed }) {
                                        if (ch != null && (ch.position - startPos).getDistance() <= touchSlop) {
                                            ch.consume()
                                            clearSelection()
                                        }
                                        break
                                    }
                                    if (ch != null && (ch.position - startPos).getDistance() > touchSlop) break
                                }
                            }
                            return@awaitEachGesture
                        }

                        // Long press activated!
                        down.consume()
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        val nx = (startPos.x / boxW).coerceIn(0f, 1f)
                        val ny = (startPos.y / boxH).coerceIn(0f, 1f)

                        var currentResult = pageText ?: session.peekCachedPageText(pageIndex)
                        if (currentResult == null) {
                            isScanning = true
                            val job = scope.launch {
                                try {
                                    val loaded = PdfPageTextReader.readPageText(session, pageIndex)
                                    pageText = loaded
                                    if (loaded.tokens.isEmpty()) {
                                        onFeedbackMessage(noTextMsg)
                                    } else {
                                        val nearest = SpatialTextSelectionMath.findNearestTokenIndex(loaded.tokens, nx, ny)
                                        if (nearest >= 0) {
                                            selStart = nearest
                                            selEnd = nearest
                                        }
                                    }
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    onFeedbackMessage(noTextMsg)
                                } finally {
                                    isScanning = false
                                }
                            }
                            // Consume remaining drag/up of this long press while scanning
                            currentOnHandleDraggingChanged(true)
                            isDraggingHandle = true
                            try {
                                while (true) {
                                    val ev = awaitPointerEvent(PointerEventPass.Main)
                                    ev.changes.forEach { if (it.positionChanged()) it.consume() }
                                    if (ev.changes.none { it.pressed }) break
                                }
                            } finally {
                                isDraggingHandle = false
                                if (job.isCompleted && pageText?.tokens.isNullOrEmpty()) {
                                    clearSelection()
                                }
                            }
                        } else if (currentResult.tokens.isEmpty()) {
                            onFeedbackMessage(noTextMsg)
                        } else {
                            pageText = currentResult
                            val anchorIdx = SpatialTextSelectionMath.findNearestTokenIndex(currentResult.tokens, nx, ny)
                            if (anchorIdx >= 0) {
                                selStart = anchorIdx
                                selEnd = anchorIdx
                                isDraggingHandle = true
                                try {
                                    while (true) {
                                        val ev = awaitPointerEvent(PointerEventPass.Main)
                                        val ch = ev.changes.firstOrNull { it.id == down.id }
                                        if (ch != null && ch.positionChanged()) {
                                            ch.consume()
                                            val curNx = (ch.position.x / boxW).coerceIn(0f, 1f)
                                            val curNy = (ch.position.y / boxH).coerceIn(0f, 1f)
                                            val focusIdx = SpatialTextSelectionMath.findNearestTokenIndex(
                                                currentResult.tokens,
                                                curNx,
                                                curNy
                                            )
                                            if (focusIdx >= 0) {
                                                selStart = minOf(anchorIdx, focusIdx)
                                                selEnd = maxOf(anchorIdx, focusIdx)
                                            }
                                        }
                                        if (ev.changes.none { it.pressed }) break
                                    }
                                } finally {
                                    isDraggingHandle = false
                                }
                            }
                        }
                    }
                }
        )

        val activeResult = pageText
        if (hasSelection && activeResult != null) {
            val tokens = activeResult.tokens
            val lo = minOf(selStart, selEnd).coerceIn(0, tokens.lastIndex)
            val hi = maxOf(selStart, selEnd).coerceIn(0, tokens.lastIndex)
            val highlightRects = remember(tokens, lo, hi) {
                SpatialTextSelectionMath.computeSelectionHighlightRects(tokens, lo, hi)
            }
            val startBounds = tokens[lo].bounds
            val endBounds = tokens[hi].bounds
            val selBox = SpatialTextSelectionMath.selectionBoundingBox(tokens, lo, hi)

            // Selected text highlight bands
            Canvas(modifier = Modifier.fillMaxSize()) {
                val padPx = 2.dp.toPx()
                val corner = 3.dp.toPx()
                for (r in highlightRects) {
                    val left = (r.left * size.width - padPx).coerceAtLeast(0f)
                    val top = (r.top * size.height - padPx * 0.5f).coerceAtLeast(0f)
                    val right = (r.right * size.width + padPx).coerceAtMost(size.width)
                    val bottom = (r.bottom * size.height + padPx * 0.5f).coerceAtMost(size.height)
                    drawRoundRect(
                        color = highlightColor,
                        topLeft = Offset(left, top),
                        size = Size((right - left).coerceAtLeast(1f), (bottom - top).coerceAtLeast(1f)),
                        cornerRadius = CornerRadius(corner, corner)
                    )
                }
            }

            // Draggable Start Handle (48dp touch target anchored at start bottom-left)
            val startAnchorX = startBounds.left * boxW
            val startAnchorY = startBounds.bottom * boxH
            SelectionTeardropHandle(
                isStart = true,
                anchorX = startAnchorX,
                anchorY = startAnchorY,
                pageWidthPx = boxW,
                pageHeightPx = boxH,
                handleColor = handleColor,
                contentDescription = startHandleCd,
                onDragStart = {
                    isDraggingHandle = true
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                },
                onDragToNormalized = { nx, ny ->
                    val hitIdx = SpatialTextSelectionMath.findNearestTokenIndex(tokens, nx, ny)
                    if (hitIdx >= 0) {
                        val fixedEnd = hi
                        if (hitIdx <= fixedEnd) {
                            selStart = hitIdx
                            selEnd = fixedEnd
                        } else {
                            selStart = fixedEnd
                            selEnd = hitIdx
                        }
                    }
                },
                onDragEnd = { isDraggingHandle = false }
            )

            // Draggable End Handle (48dp touch target anchored at end bottom-right)
            val endAnchorX = endBounds.right * boxW
            val endAnchorY = endBounds.bottom * boxH
            SelectionTeardropHandle(
                isStart = false,
                anchorX = endAnchorX,
                anchorY = endAnchorY,
                pageWidthPx = boxW,
                pageHeightPx = boxH,
                handleColor = handleColor,
                contentDescription = endHandleCd,
                onDragStart = {
                    isDraggingHandle = true
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                },
                onDragToNormalized = { nx, ny ->
                    val hitIdx = SpatialTextSelectionMath.findNearestTokenIndex(tokens, nx, ny)
                    if (hitIdx >= 0) {
                        val fixedStart = lo
                        if (hitIdx >= fixedStart) {
                            selStart = fixedStart
                            selEnd = hitIdx
                        } else {
                            selStart = hitIdx
                            selEnd = fixedStart
                        }
                    }
                },
                onDragEnd = { isDraggingHandle = false }
            )

            // Floating Popup Menu (Copy, Select all ONLY) — hidden briefly while dragging handle
            if (!isDraggingHandle && selBox != null) {
                val anchorX = (selBox.centerX * boxW).roundToInt()
                val anchorTopY = (selBox.top * boxH).roundToInt()
                val anchorBottomY = (selBox.bottom * boxH).roundToInt()
                val gapPx = with(density) { 12.dp.roundToPx() }
                val handleReservePx = with(density) { 36.dp.roundToPx() }

                Box(
                    modifier = Modifier
                        .offset { IntOffset(anchorX, anchorTopY) }
                        .size(1.dp)
                ) {
                    val positionProvider = remember(anchorTopY, anchorBottomY, gapPx, handleReservePx) {
                        object : PopupPositionProvider {
                            override fun calculatePosition(
                                anchorBounds: IntRect,
                                windowSize: IntSize,
                                layoutDirection: LayoutDirection,
                                popupContentSize: IntSize
                            ): IntOffset {
                                val x = (anchorBounds.left - popupContentSize.width / 2)
                                    .coerceIn(16, (windowSize.width - popupContentSize.width - 16).coerceAtLeast(16))
                                val selHeight = (anchorBottomY - anchorTopY).coerceAtLeast(0)
                                val aboveY = anchorBounds.top - popupContentSize.height - gapPx
                                val belowY = anchorBounds.top + selHeight + handleReservePx
                                val y = if (aboveY >= 24) {
                                    aboveY
                                } else {
                                    belowY.coerceAtMost((windowSize.height - popupContentSize.height - 24).coerceAtLeast(24))
                                }
                                return IntOffset(x, y)
                            }
                        }
                    }
                    Popup(
                        popupPositionProvider = positionProvider,
                        properties = PopupProperties(focusable = false, clippingEnabled = true)
                    ) {
                        TextSelectionPopupMenu(
                            onCopy = {
                                val text = SpatialTextSelectionMath.extractSelectedText(tokens, lo, hi)
                                    .ifBlank { activeResult.fullText }
                                if (text.isNotBlank()) {
                                    clipboard.setText(AnnotatedString(text))
                                    onFeedbackMessage(copiedMsg)
                                }
                                clearSelection()
                            },
                            onSelectAll = {
                                selStart = 0
                                selEnd = tokens.lastIndex
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        )
                    }
                }
            }
        }

        // Brief "Reading text…" indicator only while initial OCR runs on an uncached photo/image page
        AnimatedVisibility(
            visible = isScanning,
            enter = if (animationsEnabled) fadeIn(tween(150)) + scaleIn(initialScale = 0.9f) else EnterTransition.None,
            exit = if (animationsEnabled) fadeOut(tween(150)) + scaleOut(targetScale = 0.9f) else ExitTransition.None,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shadowElevation = 4.dp
            ) {
                Text(
                    text = readingMsg,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun SelectionTeardropHandle(
    isStart: Boolean,
    anchorX: Float,
    anchorY: Float,
    pageWidthPx: Float,
    pageHeightPx: Float,
    handleColor: Color,
    contentDescription: String,
    onDragStart: () -> Unit,
    onDragToNormalized: (Float, Float) -> Unit,
    onDragEnd: () -> Unit
) {
    val density = LocalDensity.current
    val hitSizeDp = 48.dp
    val hitSizePx = with(density) { hitSizeDp.toPx() }
    val bulbSizePx = with(density) { 22.dp.toPx() }
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDragTo by rememberUpdatedState(onDragToNormalized)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val currentAnchorX by rememberUpdatedState(anchorX)
    val currentAnchorY by rememberUpdatedState(anchorY)

    // Position the 48dp touch hitbox right below the word corner so the teardrop tip touches the baseline
    val offsetX = if (isStart) {
        (anchorX - hitSizePx * 0.72f).roundToInt()
    } else {
        (anchorX - hitSizePx * 0.28f).roundToInt()
    }
    val offsetY = (anchorY - with(density) { 4.dp.toPx() }).roundToInt()

    Box(
        modifier = Modifier
            .offset { IntOffset(offsetX, offsetY) }
            .size(hitSizeDp)
            .semantics { this.contentDescription = contentDescription }
            .testTag(if (isStart) "selection_start_handle" else "selection_end_handle")
            .pointerInput(isStart) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    currentOnDragStart()
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.none { it.pressed }) break
                        }
                    } finally {
                        // Final drag release handled in detectDragGestures; safeguard if lifted without moving
                        currentOnDragEnd()
                    }
                }
            }
            .pointerInput(isStart, pageWidthPx, pageHeightPx) {
                var virtualX = 0f
                var virtualY = 0f
                detectDragGestures(
                    onDragStart = {
                        virtualX = currentAnchorX
                        virtualY = currentAnchorY - with(density) { 8.dp.toPx() }
                        currentOnDragStart()
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        virtualX = (virtualX + dragAmount.x).coerceIn(0f, pageWidthPx)
                        virtualY = (virtualY + dragAmount.y).coerceIn(0f, pageHeightPx)
                        currentOnDragTo(virtualX / pageWidthPx, virtualY / pageHeightPx)
                    },
                    onDragEnd = { currentOnDragEnd() },
                    onDragCancel = { currentOnDragEnd() }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val tipX = if (isStart) size.width * 0.72f else size.width * 0.28f
            val tipY = 4.dp.toPx()
            val radius = bulbSizePx * 0.48f
            val centerX = if (isStart) tipX - radius * 0.85f else tipX + radius * 0.85f
            val centerY = tipY + radius * 1.15f

            val path = Path().apply {
                moveTo(tipX, tipY)
                if (isStart) {
                    lineTo(tipX, centerY)
                    arcTo(
                        rect = Rect(centerX - radius, centerY - radius, centerX + radius, centerY + radius),
                        startAngleDegrees = 0f,
                        sweepAngleDegrees = 270f,
                        forceMoveTo = false
                    )
                } else {
                    lineTo(tipX, centerY)
                    arcTo(
                        rect = Rect(centerX - radius, centerY - radius, centerX + radius, centerY + radius),
                        startAngleDegrees = 180f,
                        sweepAngleDegrees = -270f,
                        forceMoveTo = false
                    )
                }
                close()
            }
            drawPath(path = path, color = handleColor)
            drawCircle(
                color = Color.White.copy(alpha = 0.26f),
                radius = radius * 0.35f,
                center = Offset(centerX, centerY)
            )
        }
    }
}

@Stable
private class CopySelectAllTextToolbarState : TextToolbar {
    var visible by mutableStateOf(false)
    var anchorRect by mutableStateOf(Rect.Zero)
    var onCopyAction: (() -> Unit)? = null
    var onSelectAllAction: (() -> Unit)? = null

    override val status: TextToolbarStatus
        get() = if (visible) TextToolbarStatus.Shown else TextToolbarStatus.Hidden

    override fun showMenu(
        rect: Rect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?
    ) {
        anchorRect = rect
        onCopyAction = onCopyRequested
        onSelectAllAction = onSelectAllRequested
        visible = true
    }

    override fun hide() {
        visible = false
    }
}

/**
 * Wraps Original-format Office & Text views (DOC, PPT, Excel, PlainText) with Compose's movable
 * selection handles while replacing the Android OS floating toolbar with ONLY (Copy, Select all).
 */
@Composable
fun CustomSelectAndCopyContainer(
    allTextFallback: () -> String,
    enabled: Boolean = true,
    onSelectionActiveChanged: (Boolean) -> Unit = {},
    onFeedbackMessage: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    if (!enabled) {
        Box(modifier = modifier) {
            content()
        }
        return
    }

    val toolbar = remember { CopySelectAllTextToolbarState() }
    val clipboard = LocalClipboardManager.current
    val density = LocalDensity.current
    val copiedMsg = stringResource(R.string.msg_copied_to_clipboard)
    val currentOnSelectionActiveChanged by rememberUpdatedState(onSelectionActiveChanged)

    DisposableEffect(toolbar.visible) {
        currentOnSelectionActiveChanged(toolbar.visible)
        onDispose { currentOnSelectionActiveChanged(false) }
    }

    CompositionLocalProvider(LocalTextToolbar provides toolbar) {
        Box(modifier = modifier) {
            SelectionContainer {
                content()
            }

            if (toolbar.visible) {
                val rect = toolbar.anchorRect
                val gapPx = with(density) { 12.dp.roundToPx() }
                val handleReservePx = with(density) { 36.dp.roundToPx() }
                val positionProvider = remember(rect, gapPx, handleReservePx) {
                    object : PopupPositionProvider {
                        override fun calculatePosition(
                            anchorBounds: IntRect,
                            windowSize: IntSize,
                            layoutDirection: LayoutDirection,
                            popupContentSize: IntSize
                        ): IntOffset {
                            val centerX = ((rect.left + rect.right) * 0.5f).roundToInt()
                            val x = (centerX - popupContentSize.width / 2)
                                .coerceIn(16, (windowSize.width - popupContentSize.width - 16).coerceAtLeast(16))
                            val aboveY = rect.top.roundToInt() - popupContentSize.height - gapPx
                            val belowY = rect.bottom.roundToInt() + handleReservePx
                            val y = if (aboveY >= 24) {
                                aboveY
                            } else {
                                belowY.coerceAtMost((windowSize.height - popupContentSize.height - 24).coerceAtLeast(24))
                            }
                            return IntOffset(x, y)
                        }
                    }
                }
                Popup(
                    popupPositionProvider = positionProvider,
                    properties = PopupProperties(focusable = false, clippingEnabled = true)
                ) {
                    TextSelectionPopupMenu(
                        onCopy = {
                            val copyCb = toolbar.onCopyAction
                            if (copyCb != null) {
                                copyCb.invoke()
                                onFeedbackMessage(copiedMsg)
                            } else {
                                val fallback = allTextFallback()
                                if (fallback.isNotBlank()) {
                                    clipboard.setText(AnnotatedString(fallback))
                                    onFeedbackMessage(copiedMsg)
                                }
                            }
                            toolbar.hide()
                        },
                        onSelectAll = {
                            val selectAllCb = toolbar.onSelectAllAction
                            if (selectAllCb != null) {
                                selectAllCb.invoke()
                            } else {
                                // Already selected all or fallback
                                val fallback = allTextFallback()
                                if (fallback.isNotBlank()) {
                                    clipboard.setText(AnnotatedString(fallback))
                                    onFeedbackMessage(copiedMsg)
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}
