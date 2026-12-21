package com.hamp.vid.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FastForward
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hamp.vid.R
import com.hamp.vid.domain.SponsorCategory
import com.hamp.vid.domain.SponsorSkipBehavior
import com.hamp.vid.ui.profile.ProfileSettingsViewModel
import com.hamp.vid.ui.theme.HampVidSemantic

@Composable
fun SettingsSponsorBlockScreen(
    viewModel: ProfileSettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val enabled by viewModel.sponsorBlockEnabled.collectAsStateWithLifecycle()
    val behavior by viewModel.sponsorBlockBehavior.collectAsStateWithLifecycle()
    val enabledCategories by viewModel.sponsorBlockCategories.collectAsStateWithLifecycle()

    SettingsSubScreenScaffold(
        title = stringResource(R.string.settings_sponsorblock_title),
        onBack = onBack,
        backButtonTestTag = "settings_sponsorblock_back_button",
        modifier = modifier
    ) {
        item(key = "sponsorblock_privacy_banner") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                    .padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Shield,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "Privacy-preserving lookup",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Off by default. When enabled, HampVid sends only the first 4 characters of the video ID's SHA-256 hash to sponsor.ajay.app and matches segments on-device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = HampVidSemantic.colors.foregroundMuted
                    )
                }
            }
        }

        item(key = "sponsorblock_master_toggle") {
            SettingsSection(title = "GENERAL") {
                SettingsToggleRow(
                    icon = Icons.Outlined.FastForward,
                    label = "Enable SponsorBlock",
                    detail = "Skip or mark community-submitted segments",
                    checked = enabled,
                    onCheckedChange = { viewModel.setSponsorBlockEnabled(it) },
                    testTag = "settings_sponsorblock_enabled_switch"
                )
            }
        }

        item(key = "sponsorblock_behavior") {
            Column(modifier = Modifier.alpha(if (enabled) 1f else 0.5f)) {
                SettingsSection(title = "BEHAVIOR") {
                    SponsorSkipBehavior.entries.forEachIndexed { idx, option ->
                        if (idx > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                        }
                        val selected = behavior == option
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .selectable(
                                    selected = selected,
                                    enabled = enabled,
                                    role = Role.RadioButton,
                                    onClick = { viewModel.setSponsorBlockBehavior(option) }
                                )
                                .testTag("settings_sponsorblock_behavior_${option.key}")
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            RadioButton(
                                selected = selected,
                                enabled = enabled,
                                onClick = null
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = option.label,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = option.detail,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = HampVidSemantic.colors.foregroundMuted,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        item(key = "sponsorblock_categories") {
            Column(modifier = Modifier.alpha(if (enabled) 1f else 0.5f)) {
                SettingsSection(title = "CATEGORIES") {
                    SponsorCategory.entries.forEachIndexed { idx, category ->
                        if (idx > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                        }
                        val checked = category in enabledCategories
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .toggleable(
                                    value = checked,
                                    enabled = enabled,
                                    role = Role.Switch,
                                    onValueChange = { viewModel.setSponsorBlockCategoryEnabled(category, it) }
                                )
                                .testTag("settings_sponsorblock_cat_${category.key}")
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(Color(category.colorHex))
                                    .border(0.5.dp, MaterialTheme.colorScheme.outline, CircleShape)
                            )
                            Text(
                                text = category.label,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = checked,
                                onCheckedChange = null,
                                enabled = enabled
                            )
                        }
                    }
                }
            }
        }
    }
}
