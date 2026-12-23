@file:Suppress("ktlint:standard:function-naming")

package com.wallhub.settings

import android.os.Build
import android.text.format.Formatter
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.wallhub.android.R
import com.wallhub.android.core.designsystem.WallHubSpacing
import com.wallhub.android.core.designsystem.WallHubAlertDialog
import com.wallhub.android.core.designsystem.allFilesAccessSettingsIntent
import com.wallhub.android.core.designsystem.canWritePublicDownloadsDirectly
import com.wallhub.android.core.designsystem.label
import com.wallhub.android.core.model.AppPreferences
import com.wallhub.android.core.model.MAX_CONCURRENT_DOWNLOAD_OPTIONS
import com.wallhub.android.core.model.MpkgConversionPreset
import com.wallhub.android.core.model.isSupportedDownloadProxyUrl
import org.uwuaosp.compose.settingslib.CustomPreferenceRow
import org.uwuaosp.compose.settingslib.SettingsFooter
import org.uwuaosp.compose.settingslib.PreferenceRow
import org.uwuaosp.compose.settingslib.SwitchPreferenceRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderOpen

import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Tune

@Composable
internal fun DownloadSettingsContent(
    preferences: AppPreferences,
    proxyUrl: String,
    onProxyUrlChanged: (String) -> Unit,
    onSelectOutputDirectory: () -> Unit,
    onClearOutputDirectory: () -> Unit,
    onDownloadPreferencesChange: (Int, Int, String, Int) -> Unit,
    onMpkgConversionPresetChange: (MpkgConversionPreset) -> Unit,
    onDownloadProxyEnabledChange: (Boolean) -> Unit,
    onProxySave: (String, Boolean) -> Unit,
    workshopSourceCacheState: WorkshopSourceCacheUiState,
    onWorkshopSourceCacheEnabledChange: (Boolean) -> Unit,
    onWorkshopSourceCacheBudgetChange: (Int) -> Unit,
    onClearWorkshopSourceCache: () -> Unit,
    showMpkgSection: Boolean = true,
    showCacheFooter: Boolean = true,
    showPerformanceSection: Boolean = true,
) {
    fun saveDownloadPreferences(
        maxDownloads: Int = preferences.maxConcurrentDownloads,
        chunkConcurrency: Int = preferences.chunkDownloadConcurrency,
        nextProxyUrl: String = preferences.downloadProxyUrl,
    ) {
        onDownloadPreferencesChange(
            maxDownloads,
            chunkConcurrency,
            nextProxyUrl,
            preferences.mediaCacheLimitMb,
        )
    }

    val context = LocalContext.current
    var fileAccessGranted by remember { mutableStateOf(context.canWritePublicDownloadsDirectly()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    fileAccessGranted = context.canWritePublicDownloadsDirectly()
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    SettingsSection(title = stringResource(R.string.settings_storage_location_title)) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            item {
                PreferenceRow(
                    title = stringResource(R.string.settings_file_access_title),
                    summary =
                        stringResource(
                            if (fileAccessGranted) {
                                R.string.settings_file_access_granted
                            } else {
                                R.string.settings_file_access_required
                            },
                        ),
                    iconContent = { SettingsPreferenceIcon(Icons.Outlined.AdminPanelSettings) },
                    onClick = {
                        context.allFilesAccessSettingsIntent()?.let { intent ->
                            runCatching { context.startActivity(intent) }
                        }
                    },
                )
            }
        }
        item {
            PreferenceRow(
                title = stringResource(R.string.settings_current_export_directory),
                summary = preferences.outputDirectoryLabel ?: stringResource(R.string.settings_default_export_directory),
                iconContent = { SettingsPreferenceIcon(Icons.Outlined.FolderOpen) },
                onClick = null,
            )
        }
        item {
            SettingsActionPreference(
                title =
                    if (preferences.outputTreeUri == null) {
                        stringResource(R.string.settings_action_choose_custom_directory)
                    } else {
                        stringResource(R.string.settings_action_change_custom_directory)
                    },
                icon = Icons.Outlined.FolderOpen,
                onClick = onSelectOutputDirectory,
            )
        }
        if (preferences.outputTreeUri != null) {
            item {
                SettingsActionPreference(
                    title = stringResource(R.string.settings_action_restore_default_directory),
                    icon = Icons.Outlined.DeleteSweep,
                    onClick = onClearOutputDirectory,
                )
            }
        }
    }

    if (showMpkgSection) {
        SettingsSection(title = stringResource(R.string.settings_mpkg_conversion_title)) {
            item {
                SettingChoiceRow(
                    title = stringResource(R.string.settings_mpkg_conversion_quality),
                    selectedValue = preferences.mpkgConversionPreset,
                    values = MpkgConversionPreset.entries,
                    label = { preset -> preset.label() },
                    onSelected = onMpkgConversionPresetChange,
                    icon = Icons.Outlined.Tune,
                )
            }
        }
    }

    WorkshopSourceCacheSettings(
        enabled = preferences.workshopSourceCacheEnabled,
        budgetGiB = preferences.workshopSourceCacheBudgetGiB,
        state = workshopSourceCacheState,
        onEnabledChange = onWorkshopSourceCacheEnabledChange,
        onBudgetChange = onWorkshopSourceCacheBudgetChange,
        onClear = onClearWorkshopSourceCache,
        showFooter = showCacheFooter,
    )

    if (showPerformanceSection) {
        SettingsSection(title = stringResource(R.string.settings_download_performance_title)) {
        item {
            SettingChoiceRow(
                title = stringResource(R.string.settings_concurrent_downloads),
                selectedValue = preferences.maxConcurrentDownloads,
                values = MAX_CONCURRENT_DOWNLOAD_OPTIONS,
                label = { pluralStringResource(R.plurals.settings_download_task_count, it, it) },
                onSelected = { value -> saveDownloadPreferences(maxDownloads = value) },
                icon = Icons.Outlined.Download,
            )
        }
        item {
            SettingChoiceRow(
                title = stringResource(R.string.settings_chunks_per_download),
                selectedValue = preferences.chunkDownloadConcurrency,
                // Low values are offered on purpose: a link that cannot take a burst of connections needs a way to
                // say so, and the diagnostic difference between one chunk at a time and twelve is worth a setting.
                values = listOf(1, 2, 4, 8, 12, 16, 24, 32, 48),
                label = { value -> pluralStringResource(R.plurals.settings_chunk_count, value, value) },
                onSelected = { value -> saveDownloadPreferences(chunkConcurrency = value) },
                icon = Icons.Outlined.Tune,
            )
        }
        }
    }

    DownloadProxySettingsSection(
        preferences = preferences,
        proxyUrl = proxyUrl,
        onProxyUrlChanged = onProxyUrlChanged,
        onDownloadProxyEnabledChange = onDownloadProxyEnabledChange,
        onProxySave = onProxySave,
    )
}

/** The network proxy group split out so previews can render it on its own without the long page above it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DownloadProxySettingsSection(
    preferences: AppPreferences,
    proxyUrl: String,
    onProxyUrlChanged: (String) -> Unit,
    onDownloadProxyEnabledChange: (Boolean) -> Unit,
    onProxySave: (String, Boolean) -> Unit,
) {
    // The saved address may be empty or invalid while the switch is off; remembering that the user
    // asked to turn the proxy on lets the address field appear immediately instead of leaving the
    // hint "turn the switch on first" unactionable.
    val savedProxyAddressIsUsable = isSupportedDownloadProxyUrl(preferences.downloadProxyUrl)
    // 无效已存地址下开关为瞬时草稿态：打开仅展示输入项不持久化启用意图；有效地址下切换直接写真实启用态。
    var switchDraftOn by rememberSaveable { mutableStateOf(false) }
    val switchChecked = if (savedProxyAddressIsUsable) preferences.downloadProxyEnabled else switchDraftOn
    val draftDirty = proxyUrl != preferences.downloadProxyUrl
    // 用户语义：开关关即隐藏输入项（含脏草稿场景），脏值仅保留在状态中待重新打开继续编辑。
    val fieldsVisible = shouldShowProxyFields(switchChecked)
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    var fieldsVisibleBeforeEffect by remember { mutableStateOf(fieldsVisible) }
    LaunchedEffect(fieldsVisible) {
        // 仅组成后 false→true 的转变才自动滚到可见（避免开关贴近视口底部时用户看不到新输入区）；
        // 初始组成即可见（如无效地址态字段恒可见）不滚动，防止进页初始跳动。
        if (fieldsVisible && !fieldsVisibleBeforeEffect) bringIntoViewRequester.bringIntoView()
        fieldsVisibleBeforeEffect = fieldsVisible
    }
    SettingsSection(
        title = stringResource(R.string.settings_network_proxy_title),
        footer = {
            if (preferences.downloadProxyRequiresConfirmation) {
                SettingsFooter {
                    Column {
                        Text(
                            text = stringResource(R.string.settings_legacy_proxy_confirmation_title),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = stringResource(R.string.settings_legacy_proxy_confirmation_description),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        },
    ) {
        item {
            SwitchPreferenceRow(
                title = stringResource(R.string.settings_use_network_proxy),
                // 关闭态统一简短功能说明；无效地址态给出修复引导；未保存提示移除（关闭态字段隐藏无法承载保存动作）。
                summary =
                    if (!savedProxyAddressIsUsable) {
                        stringResource(R.string.settings_proxy_switch_disabled_hint)
                    } else {
                        stringResource(R.string.settings_use_network_proxy_description)
                    },
                checked = switchChecked,
                // 产品语义：开关永不禁用；无效地址下打开为瞬时草稿仅控显隐，保存有效地址后才持久启用。
                enabled = true,
                onCheckedChange = { on ->
                    if (savedProxyAddressIsUsable) onDownloadProxyEnabledChange(on) else switchDraftOn = on
                },
                iconContent = { SettingsPreferenceIcon(Icons.Outlined.Tune) },
            )
        }
        item(visible = fieldsVisible) {
            CustomPreferenceRow(
                modifier = Modifier.bringIntoViewRequester(bringIntoViewRequester),
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(vertical = WallHubSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(WallHubSpacing.sm),
                ) {
                    SettingsFilledTextField(
                        value = proxyUrl,
                        onValueChange = onProxyUrlChanged,
                        label = { Text(stringResource(R.string.settings_proxy_field_label)) },
                        placeholder = { Text("socks5://127.0.0.1:1080") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            onProxySave(proxyUrl, switchChecked)
                        },
                        // Saving is the gate for validation: only a well-formed address can be stored.
                        enabled =
                            isSupportedDownloadProxyUrl(proxyUrl.trim()) && draftDirty,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.settings_action_save_proxy_settings))
                    }
                }
            }
        }
    }
}

/**
 * 产品语义：地址输入项默认隐藏，仅开关意图打开时显示；旧版待确认时恒可见供修复；
 * 草稿脏时可见保证未保存摘要的保存控件可达。开关永不禁用，无效地址打开仅显示输入区不路由。
 */
internal fun shouldShowProxyFields(switchChecked: Boolean): Boolean = switchChecked

@Composable
private fun WorkshopSourceCacheSettings(
    enabled: Boolean,
    budgetGiB: Int,
    state: WorkshopSourceCacheUiState,
    onEnabledChange: (Boolean) -> Unit,
    onBudgetChange: (Int) -> Unit,
    onClear: () -> Unit,
    showFooter: Boolean = true,
) {
    val context = LocalContext.current
    var customBudget by remember(budgetGiB) { mutableStateOf(budgetGiB.toString()) }
    var showCustomDialog by rememberSaveable { mutableStateOf(false) }
    var showClearDialog by rememberSaveable { mutableStateOf(false) }
    val selectedPreset = workshopSourceCacheBudgetPreset(budgetGiB)

    SettingsSection(title = stringResource(R.string.settings_source_cache_title)) {
        item {
            SwitchPreferenceRow(
                title = stringResource(R.string.settings_source_cache_enabled),
                summary = stringResource(R.string.settings_source_cache_enabled_description),
                checked = enabled,
                iconContent = { SettingsPreferenceIcon(Icons.Outlined.FolderOpen) },
                onCheckedChange = onEnabledChange,
            )
        }
        item {
            SettingChoiceRow(
                title = stringResource(R.string.settings_source_cache_budget),
                selectedValue = selectedPreset,
                values = WorkshopSourceCacheBudgetPreset.entries,
                label = { preset ->
                    preset.budgetGiB?.let { stringResource(R.string.settings_source_cache_budget_gib, it) }
                        ?: stringResource(R.string.settings_custom_value, "$budgetGiB GiB")
                },
                onSelected = { preset ->
                    preset.budgetGiB?.let(onBudgetChange) ?: run { showCustomDialog = true }
                },
                icon = Icons.Outlined.Tune,
            )
        }
        item {
            PreferenceRow(
                title = stringResource(R.string.settings_source_cache_retained),
                summary = Formatter.formatFileSize(context, state.retainedBytes),
                iconContent = { SettingsPreferenceIcon(Icons.Outlined.Download) },
                onClick = null,
            )
        }
        item {
            SettingsActionPreference(
                title = stringResource(R.string.settings_source_cache_clear_now),
                icon = Icons.Outlined.DeleteSweep,
                onClick = { showClearDialog = true },
                enabled = !state.isClearing,
            )
        }
    }
    if (showFooter) {
        SettingsFooter {
            Column {
                Text(
                    text = stringResource(R.string.settings_source_cache_effective_limit_title),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(R.string.settings_source_cache_effective_limit_description),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }

    if (showCustomDialog) {
        val parsedBudget = parsePositiveGiB(customBudget)
        WallHubAlertDialog(
            onDismissRequest = { showCustomDialog = false },
            title = { Text(stringResource(R.string.settings_source_cache_custom_budget)) },
            text = {
                SettingsFilledTextField(
                    value = customBudget,
                    onValueChange = { customBudget = it.filter(Char::isDigit) },
                    label = { Text(stringResource(R.string.settings_source_cache_budget_gib_label)) },
                    supportingText = {
                        if (customBudget.isNotEmpty() && parsedBudget == null) {
                            Text(stringResource(R.string.settings_source_cache_budget_error))
                        }
                    },
                    isError = customBudget.isNotEmpty() && parsedBudget == null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = parsedBudget != null,
                    onClick = {
                        parsedBudget?.let(onBudgetChange)
                        showCustomDialog = false
                    },
                ) { Text(stringResource(R.string.settings_action_apply)) }
            },
            dismissButton = {
                TextButton(onClick = { showCustomDialog = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
    if (showClearDialog) {
        WallHubAlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text(stringResource(R.string.settings_source_cache_clear_confirm_title)) },
            text = { Text(stringResource(R.string.settings_source_cache_clear_confirm_description)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDialog = false
                        onClear()
                    },
                ) { Text(stringResource(R.string.settings_source_cache_clear_now)) }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}
