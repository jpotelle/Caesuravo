package com.kt.caesuravo.feature.onboarding

import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kt.caesuravo.core.designsystem.component.asString
import com.kt.caesuravo.core.designsystem.component.morphingButtonShapes
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.hilt.navigation.compose.hiltViewModel
import com.kt.caesuravo.core.designsystem.theme.DisplayProfile
import com.kt.caesuravo.core.designsystem.theme.EinkPalette
import com.kt.caesuravo.core.designsystem.theme.LocalDisplayProfile
import com.kt.caesuravo.core.designsystem.theme.LocalEinkPalette
import com.kt.caesuravo.core.designsystem.theme.caesuravoContentTransform
import com.kt.caesuravo.core.designsystem.tokens.Elevations
import com.kt.caesuravo.core.designsystem.tokens.Paddings
import com.kt.caesuravo.core.designsystem.tokens.Radii
import com.kt.caesuravo.core.designsystem.tokens.Sizes
import com.kt.caesuravo.core.designsystem.tokens.Spacing
import com.kt.caesuravo.core.resources.R

@Composable
fun OnboardingRoute(
    modifier: Modifier = Modifier,
    viewModel: OnboardingViewModel = hiltViewModel(),
) {
    OnboardingScreen(
        modifier = modifier,
        suggestedDeviceName = viewModel.suggestedDeviceName,
        onDisplayProfileSelected = viewModel::chooseDisplayProfile,
        onEinkPaletteSelected = viewModel::chooseEinkPalette,
        onComplete = viewModel::complete,
    )
}

@Composable
private fun OnboardingScreen(
    suggestedDeviceName: String,
    onDisplayProfileSelected: (DisplayProfile) -> Unit,
    onEinkPaletteSelected: (EinkPalette) -> Unit,
    onComplete: (deviceName: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var pageIndex by rememberSaveable { mutableIntStateOf(0) }
    val page = OnboardingPage.entries[pageIndex]
    val isLastPage = pageIndex == OnboardingPage.entries.lastIndex
    var deviceName by rememberSaveable { mutableStateOf(suggestedDeviceName) }
    val finish = { onComplete(deviceName) }

    Surface(color = MaterialTheme.colorScheme.background, modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .imePadding()
                .padding(Paddings.screenHorizontal),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    targetState = page,
                    transitionSpec = caesuravoContentTransform(),
                    label = "OnboardingPage",
                ) { targetPage ->
                    OnboardingPageContent(
                        page = targetPage,
                        onDisplayProfileSelected = onDisplayProfileSelected,
                        onEinkPaletteSelected = onEinkPaletteSelected,
                    ) {
                        when (targetPage) {
                            OnboardingPage.DEVICE -> OutlinedTextField(
                                value = deviceName,
                                onValueChange = { deviceName = it.take(MaxDeviceNameChars) },
                                label = { Text(stringResource(R.string.settings_device_name_title)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            else -> Unit
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = Spacing.xl),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                PageDots(pageIndex = pageIndex)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledTonalButton(
                        onClick = finish,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(Radii.full),
                    ) {
                        Text(stringResource(R.string.onboarding_skip))
                    }
                    Button(
                        onClick = {
                            if (isLastPage) {
                                finish()
                            } else {
                                pageIndex += 1
                            }
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(Radii.full),
                    ) {
                        Text(stringResource(if (isLastPage) R.string.onboarding_finish else R.string.onboarding_next))
                    }
                }
            }
        }
    }
}

@Composable
private fun OnboardingPageContent(
    page: OnboardingPage,
    onDisplayProfileSelected: (DisplayProfile) -> Unit,
    onEinkPaletteSelected: (EinkPalette) -> Unit,
    extra: @Composable () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.lg),
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
    ) {
        Surface(
            shape = RoundedCornerShape(Radii.extraLarge),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            tonalElevation = Elevations.none,
        ) {
            if (page == OnboardingPage.WELCOME) {
                Image(
                    painter = painterResource(R.drawable.ic_caesuravo_app),
                    contentDescription = null,
                    modifier = Modifier.size(OnboardingHeroIconSize),
                )
            } else {
                Icon(
                    imageVector = requireNotNull(page.icon),
                    contentDescription = null,
                    modifier = Modifier
                        .padding(Spacing.xl)
                        .size(Sizes.iconLarge),
                )
            }
        }
        Text(
            text = page.title(),
            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
            textAlign = TextAlign.Center,
        )
        Text(
            text = page.body(),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (page == OnboardingPage.APPEARANCE) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = { onDisplayProfileSelected(DisplayProfile.STANDARD) },
                    shape = RoundedCornerShape(Radii.full),
                ) {
                    Text(stringResource(R.string.onboarding_display_standard))
                }
                OutlinedButton(
                    onClick = { onDisplayProfileSelected(DisplayProfile.E_INK) },
                    shape = RoundedCornerShape(Radii.full),
                ) {
                    Text(stringResource(R.string.onboarding_display_eink))
                }
            }
        }
        if (page == OnboardingPage.APPEARANCE && LocalDisplayProfile.current == DisplayProfile.E_INK) {
            Text(stringResource(R.string.settings_eink_palette_title), style = MaterialTheme.typography.titleMedium)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                EinkPalette.entries.forEachIndexed { index, palette ->
                    SegmentedButton(
                        selected = LocalEinkPalette.current == palette,
                        onClick = { onEinkPaletteSelected(palette) },
                        shape = SegmentedButtonDefaults.itemShape(index, EinkPalette.entries.size),
                    ) {
                        Text(stringResource(if (palette == EinkPalette.COLOR) R.string.settings_eink_palette_color else R.string.settings_eink_palette_monochrome))
                    }
                }
            }
        }
        extra()
    }
}

@Composable
private fun PageDots(pageIndex: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        OnboardingPage.entries.forEachIndexed { index, _ ->
            Surface(
                modifier = Modifier
                    .size(width = if (index == pageIndex) Sizes.iconSmall else Spacing.sm, height = Spacing.sm),
                shape = RoundedCornerShape(Radii.full),
                color = if (index == pageIndex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                content = {},
            )
        }
    }
}

private val OnboardingHeroIconSize = Sizes.iconLarge + (Spacing.xl * 2)

private enum class OnboardingPage(val icon: ImageVector?) {
    WELCOME(null),
    APPEARANCE(Icons.Outlined.Contrast),
    DEVICE(Icons.Outlined.Smartphone),
    IMPORT(Icons.Outlined.FileOpen),
    DONE(Icons.Outlined.Check),
}

@Composable
private fun OnboardingPage.title(): String = when (this) {
    OnboardingPage.WELCOME -> stringResource(R.string.onboarding_welcome_title)
    OnboardingPage.APPEARANCE -> stringResource(R.string.onboarding_appearance_title)
    OnboardingPage.DEVICE -> stringResource(R.string.onboarding_device_title)
    OnboardingPage.IMPORT -> stringResource(R.string.onboarding_import_title)
    OnboardingPage.DONE -> stringResource(R.string.onboarding_done_title)
}

@Composable
private fun OnboardingPage.body(): String = when (this) {
    OnboardingPage.WELCOME -> stringResource(R.string.onboarding_welcome_body)
    OnboardingPage.APPEARANCE -> stringResource(R.string.onboarding_appearance_body)
    OnboardingPage.DEVICE -> stringResource(R.string.onboarding_device_body)
    OnboardingPage.IMPORT -> stringResource(R.string.onboarding_import_body)
    OnboardingPage.DONE -> stringResource(R.string.onboarding_done_body)
}

private const val MaxDeviceNameChars = 40
