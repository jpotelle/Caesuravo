package com.kt.caesuravo.feature.settings

import com.kt.caesuravo.core.common.appBuild
import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.foundation.layout.heightIn
import com.kt.caesuravo.core.designsystem.component.ConnectedButton
import com.kt.caesuravo.core.designsystem.component.CaesuravoConnectedButtonGroup
import com.kt.caesuravo.core.designsystem.component.morphingButtonShapes
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.DataUsage
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.kt.caesuravo.core.designsystem.theme.PagedLazyColumn
import com.kt.caesuravo.core.designsystem.theme.LocalFloatingNavigationInset
import com.kt.caesuravo.core.designsystem.dialog.ExpressiveDialogHeader
import com.kt.caesuravo.core.designsystem.dialog.ExpressiveDialogSurface
import com.kt.caesuravo.core.designsystem.tokens.Elevations
import com.kt.caesuravo.core.designsystem.tokens.Paddings
import com.kt.caesuravo.core.designsystem.tokens.Radii
import com.kt.caesuravo.core.designsystem.tokens.Sizes
import com.kt.caesuravo.core.designsystem.tokens.Spacing
import com.kt.caesuravo.core.resources.R

private val SettingsAboutBadgeSize = Sizes.badgeLarge
private val SettingsAboutMarkSize = (Sizes.iconLarge + Spacing.sm) * 1.265f

@Composable
internal fun HelpAndAboutHubCard(onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Radii.large),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = Elevations.none,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(Paddings.card),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Surface(
                modifier = Modifier.size(SettingsCategoryBadgeSize),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                contentColor = MaterialTheme.colorScheme.primary,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
                        contentDescription = null,
                        modifier = Modifier.size(Sizes.iconMedium),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_help_about_card_title),
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.settings_help_about_card_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = stringResource(R.string.settings_category_open_content_description),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun HelpAndAboutDetail(
    contentPadding: PaddingValues,
    onHelpClick: () -> Unit,
    onDiagnosticsClick: () -> Unit,
    onDataUsageClick: () -> Unit,
    onPrivacyClick: () -> Unit,
) {
    PagedLazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = SettingsPagePadding,
            top = contentPadding.calculateTopPadding() + SettingsPagePadding,
            end = SettingsPagePadding,
            bottom = contentPadding.calculateBottomPadding() + SettingsPagePadding + LocalFloatingNavigationInset.current,
        ),
        verticalArrangement = Arrangement.spacedBy(SettingsPagePadding),
    ) {
        item {
            SettingsContentContainer {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    AboutEntryGroup(
                        listOf(
                            AboutEntry(stringResource(R.string.settings_open_help_title), stringResource(R.string.settings_open_help_subtitle), Icons.AutoMirrored.Outlined.HelpOutline, onHelpClick),
                            AboutEntry(stringResource(R.string.settings_open_diagnostics_title), stringResource(R.string.settings_open_diagnostics_subtitle), Icons.Outlined.BugReport, onDiagnosticsClick),
                            AboutEntry(stringResource(R.string.settings_open_data_usage_title), stringResource(R.string.settings_open_data_usage_subtitle), Icons.Outlined.DataUsage, onDataUsageClick),
                            AboutEntry(stringResource(R.string.privacy_title), stringResource(R.string.privacy_open_subtitle), Icons.Outlined.Shield, onPrivacyClick),
                        ),
                    )
                    Spacer(modifier = Modifier.height(Spacing.xs))
                    Text(
                        text = stringResource(R.string.settings_about_section_title),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    SettingsAboutSection()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SettingsAboutSection() {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val documentationUrl = stringResource(R.string.caesuravo_documentation_url)
    var showShareDialog by rememberSaveable { mutableStateOf(false) }
    val build = remember(context) { context.appBuild() }
    val shareTitle = stringResource(R.string.about_share)
    val shareText = stringResource(R.string.about_share_text)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(Radii.extraLargeIncreased),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = Elevations.none,
        ) {
            Column(
                modifier = Modifier.padding(Spacing.xl),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                Surface(
                    modifier = Modifier.size(SettingsAboutBadgeSize),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(R.drawable.ic_caesuravo_mark),
                            contentDescription = null,
                            modifier = Modifier.size(SettingsAboutMarkSize),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(Spacing.xs))
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.app_tagline),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(R.string.about_feature_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(Spacing.sm))
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                ) {
                    Text(
                        text = stringResource(
                            R.string.about_version,
                            build.versionName,
                            build.buildNumber,
                        ),
                        modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Spacer(modifier = Modifier.height(Spacing.md))
                CaesuravoConnectedButtonGroup(
                    buttons = listOf(
                        ConnectedButton(stringResource(R.string.about_link_source), Icons.Outlined.Code) { uriHandler.openUri(CAESURAVO_GITHUB_URL) },
                        ConnectedButton(stringResource(R.string.about_link_guide), Icons.AutoMirrored.Outlined.MenuBook) { uriHandler.openUri(documentationUrl) },
                        ConnectedButton(stringResource(R.string.about_link_releases), Icons.Outlined.NewReleases) { uriHandler.openUri(CAESURAVO_RELEASES_URL) },
                    ),
                    iconAboveLabel = true,
                )
                Spacer(modifier = Modifier.height(Spacing.sm))
                Text(
                    text = stringResource(R.string.about_credit),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(R.string.about_made_in),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        FilledTonalButton(
            onClick = { showShareDialog = true },
            shapes = morphingButtonShapes(),
            modifier = Modifier.fillMaxWidth().heightIn(min = ButtonDefaults.MediumContainerHeight),
        ) {
            Icon(imageVector = Icons.Outlined.IosShare, contentDescription = null, modifier = Modifier.size(Sizes.icon))
            Spacer(modifier = Modifier.width(Spacing.sm))
            Text(text = shareTitle, style = MaterialTheme.typography.titleSmall, maxLines = 1)
        }
    }

    if (showShareDialog) {
        ShareCaesuravoDialog(
            initialMessage = shareText,
            chooserTitle = shareTitle,
            onDismissRequest = { showShareDialog = false },
            onShare = { message ->
                context.shareApp(shareTitle, message)
            },
        )
    }
}

private data class AboutEntry(val title: String, val subtitle: String, val icon: ImageVector, val onClick: () -> Unit)

/** M3 Expressive segmented list: rows a hair apart, the group's outer corners round and the inner ones tight. */
@Composable
private fun AboutEntryGroup(entries: List<AboutEntry>) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs / 2)) {
        entries.forEachIndexed { index, entry ->
            val top = if (index == 0) Radii.extraLargeIncreased else Radii.extraSmall
            val bottom = if (index == entries.lastIndex) Radii.extraLargeIncreased else Radii.extraSmall
            Surface(
                onClick = entry.onClick,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    SettingsIconBubble(icon = entry.icon, selected = false)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(entry.title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold))
                        Text(entry.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun ShareCaesuravoDialog(
    initialMessage: String,
    chooserTitle: String,
    onDismissRequest: () -> Unit,
    onShare: (message: String) -> Unit,
) {
    var message by rememberSaveable { mutableStateOf(initialMessage) }

    ExpressiveDialogSurface(
        onDismissRequest = onDismissRequest,
        scrollable = true,
        animateContentSize = false,
    ) {
        ExpressiveDialogHeader(
            icon = Icons.Outlined.IosShare,
            title = chooserTitle,
            supportingText = stringResource(R.string.share_app_dialog_subtitle),
        )

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(Radii.medium),
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = Elevations.none,
        ) {
            Column(
                modifier = Modifier.padding(Paddings.card),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                )
                Text(
                    text = initialMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        OutlinedTextField(
            value = message,
            onValueChange = { message = it },
            label = { Text(stringResource(R.string.share_app_message_label)) },
            minLines = 4,
            modifier = Modifier.fillMaxWidth(),
        )

        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(
                text = stringResource(R.string.share_app_link_note),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = CAESURAVO_GITHUB_URL,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(android.R.string.cancel))
            }
            Button(
                onClick = {
                    onShare(message)
                    onDismissRequest()
                },
                shape = Radii.buttonShape,
            ) {
                Icon(imageVector = Icons.Outlined.IosShare, contentDescription = null, modifier = Modifier.size(Sizes.iconSmall))
                Spacer(modifier = Modifier.width(Spacing.xs))
                Text(stringResource(R.string.share_app_button, stringResource(R.string.app_name)))
            }
        }
    }
}

private fun android.content.Context.shareApp(
    chooserTitle: String,
    message: String,
) {
    val body = buildString {
        val trimmed = message.trim()
        if (trimmed.isNotEmpty()) {
            append(trimmed)
            append("\n\n")
        }
        append(CAESURAVO_GITHUB_URL)
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, body)
    }
    startActivity(Intent.createChooser(intent, chooserTitle))
}
