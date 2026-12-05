package com.wallhub.android.core.designsystem

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.wallhub.android.core.mpkg.CompositionOrientationCompat
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.wallhub.android.R
import com.wallhub.android.core.model.MpkgConversionPreset

internal data class MpkgConversionOption(
    val preset: MpkgConversionPreset,
    @StringRes val labelRes: Int,
    @StringRes val compactDescriptionRes: Int,
    @StringRes val policyPreviewRes: Int,
)

private val MPKG_CONVERSION_OPTIONS =
    listOf(
        MpkgConversionOption(
            preset = MpkgConversionPreset.BALANCED,
            labelRes = R.string.mpkg_preset_standard,
            compactDescriptionRes = R.string.mpkg_preset_compact_balanced,
            policyPreviewRes = R.string.mpkg_preset_standard_preview,
        ),
        MpkgConversionOption(
            preset = MpkgConversionPreset.COMPATIBILITY,
            labelRes = R.string.mpkg_preset_compatibility,
            compactDescriptionRes = R.string.mpkg_preset_compact_compatibility,
            policyPreviewRes = R.string.mpkg_preset_compatibility_preview,
        ),
        MpkgConversionOption(
            preset = MpkgConversionPreset.HIGH_QUALITY,
            labelRes = R.string.mpkg_preset_high_quality,
            compactDescriptionRes = R.string.mpkg_preset_compact_high_quality,
            policyPreviewRes = R.string.mpkg_preset_high_quality_preview,
        ),
        MpkgConversionOption(
            preset = MpkgConversionPreset.EXTREME_QUALITY,
            labelRes = R.string.mpkg_preset_extreme_quality,
            compactDescriptionRes = R.string.mpkg_preset_compact_extreme_quality,
            policyPreviewRes = R.string.mpkg_preset_extreme_quality_preview,
        ),
    )

private fun mpkgConversionOptions(): List<MpkgConversionOption> = MPKG_CONVERSION_OPTIONS

@Composable
internal fun MpkgConversionOptions(
    preset: MpkgConversionPreset,
    onPresetSelected: (MpkgConversionPreset) -> Unit,
    preserveAudio: Boolean,
    onPreserveAudioChanged: (Boolean) -> Unit,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val selectedOption = mpkgConversionOptions().first { option -> option.preset == preset }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (compact) WallHubSpacing.xs else WallHubSpacing.sm),
    ) {
        Column(
            modifier = Modifier.selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(WallHubSpacing.xs),
        ) {
            mpkgConversionOptions().chunked(2).forEach { rowOptions ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(WallHubSpacing.xs),
                ) {
                    rowOptions.forEach { option ->
                        MpkgConversionPresetCard(
                            option = option,
                            selected = option.preset == preset,
                            onClick = { onPresetSelected(option.preset) },
                            modifier = Modifier.weight(1f),
                            compact = compact,
                        )
                    }
                    if (rowOptions.size == 1) Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
        Text(
            text = stringResource(selectedOption.policyPreviewRes),
            style = MaterialTheme.typography.bodySmall,
            color =
                if (preset == MpkgConversionPreset.EXTREME_QUALITY) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
        )
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable { onPreserveAudioChanged(!preserveAudio) }
                    .padding(vertical = if (compact) WallHubSpacing.xxs else WallHubSpacing.xs),
            horizontalArrangement = Arrangement.spacedBy(WallHubSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.detail_preserve_audio), style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(R.string.detail_preserve_audio_compact),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = preserveAudio, onCheckedChange = onPreserveAudioChanged)
        }
        val context = LocalContext.current
        var compositionOrientationFix by remember {
            mutableStateOf(CompositionOrientationCompat.isEnabled(context))
        }
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable {
                        val next = !compositionOrientationFix
                        compositionOrientationFix = next
                        CompositionOrientationCompat.setEnabled(context, next)
                    }
                    .padding(vertical = if (compact) WallHubSpacing.xxs else WallHubSpacing.xs),
            horizontalArrangement = Arrangement.spacedBy(WallHubSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.detail_composition_orientation_fix), style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(R.string.detail_composition_orientation_fix_compact),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = compositionOrientationFix, onCheckedChange = { next ->
                compositionOrientationFix = next
                CompositionOrientationCompat.setEnabled(context, next)
            })
        }
    }
}

@Composable
internal fun MpkgConversionPreset.label(): String =
    stringResource(mpkgConversionOptions().first { option -> option.preset == this }.labelRes)

@Composable
private fun MpkgConversionPresetCard(
    option: MpkgConversionOption,
    selected: Boolean,
    onClick: () -> Unit,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val style = wallHubStyle()
    val selection = style.selection
    Surface(
        modifier =
            modifier
                .heightIn(min = if (compact) 68.dp else 88.dp)
                .clip(MaterialTheme.shapes.large)
                .selectable(selected = selected, onClick = onClick, role = Role.RadioButton),
        shape = MaterialTheme.shapes.large,
        color =
            if (selected) {
                selection.container
            } else {
                MaterialTheme.colorScheme.surfaceContainerHighest
            },
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = WallHubSpacing.sm, vertical = WallHubSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                Text(
                    stringResource(option.labelRes),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (selected) selection.content else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    stringResource(option.compactDescriptionRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selected) selection.supportingContent else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    tint = selection.content,
                    modifier = Modifier.padding(start = WallHubSpacing.xs).size(18.dp),
                )
            }
        }
    }
}
