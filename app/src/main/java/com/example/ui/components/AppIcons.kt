package com.example.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LocalMaterialIconsEnabled
import com.example.ui.theme.bouncyPressScale

@Immutable
data class StyledIconColors(
    val background: Color,
    val icon: Color
)

/**
 * Icon provider switching between:
 * - ON: Android Material Rounded icon design ([Icons.Rounded])
 * - OFF: Normal Jetpack Compose Material icons ([Icons.Filled])
 */
object AppIcons {

    fun styledColors(accentColor: Color): StyledIconColors {
        val lum = accentColor.luminance()
        val bgRatio = if (lum > 0.70f) 0.70f else 0.84f
        val fgRatio = if (lum > 0.45f) 0.68f else 0.52f
        return StyledIconColors(
            background = lerp(accentColor, Color.White, bgRatio),
            icon = lerp(accentColor, Color.Black, fgRatio)
        )
    }

    @Composable
    fun scaledSize(baseSize: Dp): Dp =
        if (LocalMaterialIconsEnabled.current) baseSize * 1.10f else baseSize

    @Composable fun search(): ImageVector =
        if (LocalMaterialIconsEnabled.current) Icons.Rounded.Search else Icons.Filled.Search

    @Composable fun settings(): ImageVector =
        if (LocalMaterialIconsEnabled.current) Icons.Rounded.Settings else Icons.Filled.Settings

    @Composable fun close(): ImageVector =
        if (LocalMaterialIconsEnabled.current) Icons.Rounded.Close else Icons.Filled.Close

    @Composable fun arrowBack(): ImageVector =
        if (LocalMaterialIconsEnabled.current) Icons.AutoMirrored.Rounded.ArrowBack else Icons.AutoMirrored.Filled.ArrowBack

    @Composable fun moreVert(): ImageVector =
        if (LocalMaterialIconsEnabled.current) Icons.Rounded.MoreVert else Icons.Filled.MoreVert

    @Composable fun refresh(): ImageVector =
        if (LocalMaterialIconsEnabled.current) Icons.Rounded.Refresh else Icons.Filled.Refresh

    @Composable fun share(): ImageVector =
        if (LocalMaterialIconsEnabled.current) Icons.Rounded.Share else Icons.Filled.Share

    @Composable fun screenRotation(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedScreenRotation else AppExtendedIcons.filledScreenRotation

    @Composable fun info(): ImageVector =
        if (LocalMaterialIconsEnabled.current) Icons.Rounded.Info else Icons.Filled.Info

    @Composable fun check(): ImageVector =
        if (LocalMaterialIconsEnabled.current) Icons.Rounded.Check else Icons.Filled.Check

    @Composable fun sort(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.autoMirroredRoundedSort else AppExtendedIcons.autoMirroredFilledSort

    @Composable fun darkMode(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedDarkMode else AppExtendedIcons.filledDarkMode

    @Composable fun lightMode(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedLightMode else AppExtendedIcons.filledLightMode

    @Composable fun brightnessAuto(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedBrightnessAuto else AppExtendedIcons.filledBrightnessAuto

    @Composable fun selectAll(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedSelectAll else AppExtendedIcons.filledSelectAll

    @Composable fun copy(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedContentCopy else AppExtendedIcons.filledContentCopy

    @Composable fun viewCarousel(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedViewCarousel else AppExtendedIcons.filledViewCarousel

    @Composable fun viewStream(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedViewStream else AppExtendedIcons.filledViewStream

    @Composable fun rename(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedDriveFileRenameOutline else AppExtendedIcons.filledDriveFileRenameOutline

    @Composable fun print(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedPrint else AppExtendedIcons.filledPrint

    @Composable fun delete(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedDeleteOutline else Icons.Filled.Delete

    @Composable fun folder(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedFolder else AppExtendedIcons.filledFolder

    @Composable fun folderOpen(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedFolderOpen else AppExtendedIcons.filledFolderOpen

    @Composable fun createNewFolder(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedCreateNewFolder else AppExtendedIcons.filledCreateNewFolder

    @Composable fun fileOpen(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedFileOpen else AppExtendedIcons.filledFileOpen

    @Composable fun storage(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedStorage else AppExtendedIcons.filledStorage

    @Composable fun palette(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedPalette else AppExtendedIcons.filledPalette

    @Composable fun calendarToday(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedCalendarToday else AppExtendedIcons.filledCalendarToday

    @Composable fun lock(): ImageVector =
        if (LocalMaterialIconsEnabled.current) Icons.Rounded.Lock else Icons.Filled.Lock

    @Composable fun visibility(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedVisibility else AppExtendedIcons.filledVisibility

    @Composable fun visibilityOff(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedVisibilityOff else AppExtendedIcons.filledVisibilityOff

    @Composable fun insertDriveFile(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.autoMirroredRoundedInsertDriveFile else AppExtendedIcons.autoMirroredFilledInsertDriveFile

    @Composable fun errorOutline(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedErrorOutline else AppExtendedIcons.filledErrorOutline

    @Composable fun checkCircle(): ImageVector =
        if (LocalMaterialIconsEnabled.current) Icons.Rounded.CheckCircle else Icons.Filled.CheckCircle

    @Composable fun radioButtonUnchecked(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedRadioButtonUnchecked else AppExtendedIcons.filledRadioButtonUnchecked

    @Composable fun cropPortrait(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedCropPortrait else AppExtendedIcons.filledCropPortrait

    @Composable fun cropLandscape(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedCropLandscape else AppExtendedIcons.filledCropLandscape

    @Composable fun chevronRight(): ImageVector =
        if (LocalMaterialIconsEnabled.current) Icons.AutoMirrored.Rounded.KeyboardArrowRight else Icons.AutoMirrored.Filled.KeyboardArrowRight

    @Composable fun arrowUp(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedKeyboardArrowUp else AppExtendedIcons.filledKeyboardArrowUp

    @Composable fun arrowDown(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedKeyboardArrowDown else AppExtendedIcons.filledKeyboardArrowDown

    @Composable fun pdf(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedPictureAsPdf else AppExtendedIcons.filledPictureAsPdf

    @Composable fun doc(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedDescription else AppExtendedIcons.filledDescription

    @Composable fun excel(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedTableChart else AppExtendedIcons.filledTableChart

    @Composable fun ppt(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedSlideshow else AppExtendedIcons.filledSlideshow

    @Composable fun textDoc(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.autoMirroredRoundedNotes else AppExtendedIcons.autoMirroredFilledNotes

    @Composable fun zoomIn(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedZoomIn else AppExtendedIcons.filledZoomIn

    @Composable fun zoomOut(): ImageVector =
        if (LocalMaterialIconsEnabled.current) AppExtendedIcons.roundedZoomOut else AppExtendedIcons.filledZoomOut
}

@Composable
fun TopBarActionButton(
    onClick: () -> Unit,
    accentColor: Color,
    plainTint: Color,
    modifier: Modifier = Modifier,
    buttonSize: Dp = 34.dp,
    cornerRadius: Dp = 10.dp,
    content: @Composable (tint: Color) -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val bounceModifier = modifier.bouncyPressScale(
        interactionSource = interactionSource,
        pressedScale = 0.84f
    )
    if (LocalMaterialIconsEnabled.current) {
        val colors = AppIcons.styledColors(accentColor)
        Box(
            modifier = bounceModifier
                .minimumInteractiveComponentSize()
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = ripple(bounded = false, radius = 22.dp),
                    role = Role.Button,
                    onClick = onClick
                ),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(cornerRadius),
                color = colors.background,
                contentColor = colors.icon,
                border = BorderStroke(0.8.dp, colors.icon.copy(alpha = 0.18f)),
                modifier = Modifier.size(buttonSize)
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    content(colors.icon)
                }
            }
        }
    } else {
        IconButton(
            onClick = onClick,
            interactionSource = interactionSource,
            modifier = bounceModifier.minimumInteractiveComponentSize()
        ) {
            content(plainTint)
        }
    }
}

