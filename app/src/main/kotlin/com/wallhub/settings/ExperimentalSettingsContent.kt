@file:Suppress("ktlint:standard:function-naming")

package com.wallhub.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.wallhub.android.R
import com.wallhub.android.core.model.AppPreferences
import com.wallhub.android.core.model.SteamAccessPhase
import com.wallhub.android.core.model.SteamAccessState
import org.uwuaosp.compose.settingslib.SwitchPreferenceRow

/** Options that are not stable enough for the main category pages yet live here until they settle. */
@Composable
internal fun ExperimentalSettingsContent(
    preferences: AppPreferences,
    steamAccessState: SteamAccessState,
    onSteamAccessEnabledChange: (Boolean) -> Unit,
    onSteamAccessDohEndpointsChange: (List<String>, Set<String>) -> Unit,
    onRefreshSteamAccess: () -> Unit,
    onBenchmarkDoh: suspend () -> Unit,
    onOnlineChunkPlaybackEnabledChange: (Boolean) -> Unit,
    onOnlineStreamCacheLimitChange: (Int) -> Unit,
    onClearOnlineStreamCache: () -> Unit,
) {
    SettingsSection(
        title = stringResource(R.string.settings_experimental_group_steam_direct),
    ) {
        item {
            SwitchPreferenceRow(
                title = stringResource(R.string.settings_steam_automatic_anti_blocking),
                summary = steamAccessState.summary(),
                checked = preferences.steamAccessEnabled,
                iconContent = { SettingsPreferenceIcon(Icons.Outlined.Language) },
                onCheckedChange = onSteamAccessEnabledChange,
            )
        }
        item {
            SteamAccessDohEndpointsSetting(
                endpoints = preferences.steamAccessDohEndpoints,
                disabledEndpoints = preferences.steamAccessDisabledDohEndpoints,
                endpointStatuses = steamAccessState.dohEndpointStatuses,
                onSave = onSteamAccessDohEndpointsChange,
                onBenchmarkDoh = onBenchmarkDoh,
            )
        }
        item {
            SettingsActionPreference(
                title = stringResource(R.string.settings_action_check_routes_again),
                icon = Icons.Outlined.Refresh,
                onClick = onRefreshSteamAccess,
                enabled =
                    preferences.steamAccessEnabled &&
                    steamAccessState.phase != SteamAccessPhase.RESOLVING,
            )
        }
    }
    SettingsSection(
        title = stringResource(R.string.settings_experimental_group_online_playback),
    ) {
        item {
            SwitchPreferenceRow(
                title = stringResource(R.string.settings_steamkit_chunk_streaming),
                summary = stringResource(R.string.settings_steamkit_chunk_streaming_description),
                checked = preferences.onlineChunkPlaybackEnabled,
                iconContent = { SettingsPreferenceIcon(Icons.Outlined.PlayArrow) },
                onCheckedChange = onOnlineChunkPlaybackEnabledChange,
            )
        }
        item {
            SteamStreamCacheSetting(
                cacheLimitMb = preferences.mediaCacheLimitMb,
                onCacheLimitChange = onOnlineStreamCacheLimitChange,
            )
        }
        item {
            SettingsActionPreference(
                title = stringResource(R.string.settings_clear_streaming_cache),
                icon = Icons.Outlined.DeleteSweep,
                onClick = onClearOnlineStreamCache,
            )
        }
    }
}