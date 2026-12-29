package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.DocumentSearchMatch
import com.example.ui.theme.AppMotionPolicy
import com.example.ui.theme.LocalAnimationsEnabled
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Compact in-reader Find bar with live match counter, progressive OCR scanning spinner,
 * accessible 48.dp prev/next/close buttons, and optional snippet preview pill.
 */
@Composable
fun FindInDocumentBar(
    query: String,
    onQueryChange: (String) -> Unit,
    matchCount: Int,
    activeMatchIndex: Int,
    isScanning: Boolean,
    scannedPages: Int,
    totalPages: Int,
    activeMatch: DocumentSearchMatch?,
    accentColor: Color,
    surfaceColor: Color,
    contentColor: Color,
    onPrevMatch: () -> Unit,
    onNextMatch: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) {
        delay(80L)
        runCatching { focusRequester.requestFocus() }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = surfaceColor,
            contentColor = contentColor,
            border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f)),
            shadowElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("viewer_find_bar")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .padding(start = 12.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = AppIcons.search(),
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (query.isEmpty()) {
                        Text(
                            text = stringResource(R.string.find_placeholder),
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentColor.copy(alpha = 0.55f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = contentColor),
                        cursorBrush = SolidColor(accentColor),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                if (matchCount > 0) {
                                    onNextMatch()
                                }
                                keyboardController?.hide()
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                            .testTag("viewer_find_input")
                    )
                }

                if (query.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 4.dp)
                    ) {
                        if (isScanning) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = accentColor,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        val statusLabel = when {
                            matchCount > 0 -> "${activeMatchIndex + 1}/$matchCount"
                            isScanning && totalPages > 0 -> "$scannedPages/$totalPages"
                            else -> "0"
                        }
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = if (matchCount > 0) accentColor else contentColor.copy(alpha = 0.6f),
                            modifier = Modifier.testTag("viewer_find_counter")
                        )
                    }
                }

                IconButton(
                    onClick = onPrevMatch,
                    enabled = matchCount > 0,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("viewer_find_prev_button")
                ) {
                    Icon(
                        imageVector = AppIcons.arrowUp(),
                        contentDescription = stringResource(R.string.find_prev_match),
                        tint = if (matchCount > 0) contentColor else contentColor.copy(alpha = 0.35f)
                    )
                }

                IconButton(
                    onClick = onNextMatch,
                    enabled = matchCount > 0,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("viewer_find_next_button")
                ) {
                    Icon(
                        imageVector = AppIcons.arrowDown(),
                        contentDescription = stringResource(R.string.find_next_match),
                        tint = if (matchCount > 0) contentColor else contentColor.copy(alpha = 0.35f)
                    )
                }

                IconButton(
                    onClick = {
                        keyboardController?.hide()
                        onClose()
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("viewer_find_close_button")
                ) {
                    Icon(
                        imageVector = AppIcons.close(),
                        contentDescription = stringResource(R.string.find_close),
                        tint = contentColor
                    )
                }
            }
        }

        if (query.isNotBlank() && (activeMatch != null || (!isScanning && matchCount == 0))) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("viewer_find_snippet")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (activeMatch != null) {
                        val locBadge = if (activeMatch.rowIndex >= 0 && activeMatch.unitLabel != "Page") {
                            "${activeMatch.unitLabel} • R${activeMatch.rowIndex + 1}"
                        } else {
                            "${activeMatch.unitLabel} ${activeMatch.pageIndex + 1}"
                        }
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = accentColor.copy(alpha = 0.16f)
                        ) {
                            Text(
                                text = locBadge,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = accentColor,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = activeMatch.snippet,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.find_no_matches),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

/**
 * Dialog triggered by tapping the bottom page indicator pill.
 * Supports both direct numeric entry and a smooth slider scrubber.
 */
@Composable
fun GoToPageDialog(
    currentPageOneBased: Int,
    totalPages: Int,
    unitLabel: String,
    accentColor: Color,
    onDismiss: () -> Unit,
    onJumpToPage: (Int) -> Unit
) {
    val safeTotal = totalPages.coerceAtLeast(1)
    val initial = currentPageOneBased.coerceIn(1, safeTotal)
    var inputText by remember(initial) { mutableStateOf(initial.toString()) }
    var sliderVal by remember(initial) { mutableFloatStateOf(initial.toFloat()) }
    val focusRequester = remember { FocusRequester() }
    val parsedNumber = inputText.toIntOrNull()
    val isValid = parsedNumber != null && parsedNumber in 1..safeTotal
    val isSlide = unitLabel.equals("Slide", ignoreCase = true)

    LaunchedEffect(Unit) {
        delay(80L)
        runCatching { focusRequester.requestFocus() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(if (isSlide) R.string.go_to_slide_title else R.string.go_to_page_title),
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }.take(6)
                        inputText = digits
                        digits.toIntOrNull()?.let { n ->
                            if (n in 1..safeTotal) {
                                sliderVal = n.toFloat()
                            }
                        }
                    },
                    label = {
                        Text(
                            stringResource(
                                if (isSlide) R.string.go_to_slide_input_label else R.string.go_to_page_input_label,
                                safeTotal
                            )
                        )
                    },
                    singleLine = true,
                    isError = inputText.isNotEmpty() && !isValid,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Go
                    ),
                    keyboardActions = KeyboardActions(
                        onGo = {
                            if (isValid && parsedNumber != null) {
                                onJumpToPage(parsedNumber - 1)
                            }
                        }
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .testTag("go_to_page_input")
                )

                if (safeTotal > 1) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Slider(
                            value = sliderVal.coerceIn(1f, safeTotal.toFloat()),
                            onValueChange = { v ->
                                sliderVal = v
                                inputText = v.roundToInt().coerceIn(1, safeTotal).toString()
                            },
                            valueRange = 1f..safeTotal.toFloat(),
                            modifier = Modifier.testTag("go_to_page_slider")
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "1",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "${sliderVal.roundToInt().coerceIn(1, safeTotal)} / $safeTotal",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = accentColor
                            )
                            Text(
                                text = "$safeTotal",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val target = (parsedNumber ?: sliderVal.roundToInt()).coerceIn(1, safeTotal)
                    onJumpToPage(target - 1)
                },
                enabled = isValid,
                modifier = Modifier.testTag("go_to_page_confirm_button")
            ) {
                Text(stringResource(R.string.go_to_page_action))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("go_to_page_cancel_button")
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
fun PasswordUnlockPane(
    docName: String,
    accentColor: Color,
    isIncorrectPassword: Boolean,
    attemptNonce: Int,
    topClearance: Dp,
    onSubmitPassword: (String) -> Unit,
    onCancel: () -> Unit
) {
    var passwordInput by remember(docName) { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var editedSinceError by remember(attemptNonce) { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val badgeColors = AppIcons.styledColors(accentColor)
    val showError = isIncorrectPassword && !editedSinceError

    LaunchedEffect(Unit) {
        delay(120L)
        runCatching { focusRequester.requestFocus() }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = topClearance + 16.dp, bottom = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = 4.dp,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 420.dp)
                .testTag("password_unlock_card")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = badgeColors.background,
                    border = BorderStroke(1.dp, badgeColors.icon.copy(alpha = 0.20f)),
                    modifier = Modifier.size(56.dp)
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = AppIcons.lock(),
                            contentDescription = stringResource(R.string.cd_locked_document),
                            tint = badgeColors.icon,
                            modifier = Modifier.size(AppIcons.scaledSize(28.dp))
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.locked_document_title),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                    textAlign = TextAlign.Center
                )

                OutlinedTextField(
                    value = passwordInput,
                    onValueChange = {
                        passwordInput = it
                        editedSinceError = true
                    },
                    label = { Text(stringResource(R.string.password_field_label)) },
                    singleLine = true,
                    isError = showError,
                    supportingText = if (showError) {
                        {
                            Text(
                                text = stringResource(R.string.password_incorrect_error),
                                modifier = Modifier.testTag("password_error_text")
                            )
                        }
                    } else {
                        null
                    },
                    visualTransformation = if (passwordVisible) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (passwordInput.isNotEmpty()) {
                                keyboardController?.hide()
                                onSubmitPassword(passwordInput)
                            }
                        }
                    ),
                    trailingIcon = {
                        IconButton(
                            onClick = { passwordVisible = !passwordVisible },
                            modifier = Modifier.testTag("password_visibility_toggle")
                        ) {
                            Icon(
                                imageVector = if (passwordVisible) {
                                    AppIcons.visibilityOff()
                                } else {
                                    AppIcons.visibility()
                                },
                                contentDescription = stringResource(
                                    if (passwordVisible) R.string.cd_hide_password else R.string.cd_show_password
                                )
                            )
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .testTag("password_input_field")
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            keyboardController?.hide()
                            onCancel()
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("unlock_cancel_button")
                    ) {
                        Text(stringResource(R.string.action_cancel))
                    }

                    Button(
                        onClick = {
                            keyboardController?.hide()
                            onSubmitPassword(passwordInput)
                        },
                        enabled = passwordInput.isNotEmpty(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("unlock_document_button")
                    ) {
                        Text(stringResource(R.string.action_unlock))
                    }
                }
            }
        }
    }
}

@Composable
fun PageIndicatorPill(
    text: String,
    pillColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    val animationsEnabled = LocalAnimationsEnabled.current
    val clickableModifier = if (onClick != null) {
        Modifier
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .clickable(
                role = Role.Button,
                indication = ripple(),
                interactionSource = null,
                onClickLabel = stringResource(R.string.cd_jump_to_page),
                onClick = onClick
            )
    } else {
        Modifier
    }

    Box(
        modifier = modifier.then(clickableModifier),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = CircleShape,
            color = pillColor,
            border = BorderStroke(0.8.dp, pillColor.copy(alpha = 0.75f)),
            shadowElevation = 0.dp
        ) {
            AnimatedContent(
                targetState = text,
                transitionSpec = {
                    if (!animationsEnabled) {
                        (EnterTransition.None togetherWith ExitTransition.None)
                            .using(SizeTransform(clip = false))
                    } else {
                        (fadeIn(tween(160, easing = AppMotionPolicy.SmoothEasing)) +
                            slideInVertically(tween(170, easing = AppMotionPolicy.SmoothEasing)) { it / 3 })
                            .togetherWith(
                                fadeOut(tween(110)) + slideOutVertically(tween(110)) { -it / 3 }
                            )
                            .using(SizeTransform(clip = false))
                    }
                },
                label = "pageIndicatorText"
            ) { currentText ->
                Text(
                    text = currentText,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = contentColor,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }
        }
    }
}
