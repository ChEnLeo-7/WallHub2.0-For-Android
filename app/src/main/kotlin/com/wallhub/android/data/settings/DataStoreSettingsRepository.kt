package com.wallhub.android.data.settings

import com.wallhub.android.core.database.AppPreferencesStore
import com.wallhub.android.core.model.AccentPreference
import com.wallhub.android.core.model.AppPreferences
import com.wallhub.android.core.model.HomeCardAction
import com.wallhub.android.core.model.HomePaginationMode
import com.wallhub.android.core.model.LocalWallpaperViewMode
import com.wallhub.android.core.model.MpkgConversionPreset
import com.wallhub.android.core.model.SettingsRepository
import com.wallhub.android.core.model.SteamAccessMode
import com.wallhub.android.core.model.SteamWorkshopDataSource
import com.wallhub.android.core.model.ThemeContrastLevel
import com.wallhub.android.core.model.ThemePreference
import com.wallhub.android.core.model.ThemeSchemeStyle
import com.wallhub.android.core.model.VisualStyle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject

class DataStoreSettingsRepository
    @Inject
    constructor(
        private val store: AppPreferencesStore,
        private val steamApiCredentialRepository: SteamApiCredentialRepository,
    ) : SettingsRepository {
        override val preferences: Flow<AppPreferences> =
            combine(store.preferences, steamApiCredentialRepository.apiKey) { preferences, apiKey ->
                preferences.copy(steamApiKey = apiKey)
            }

        override suspend fun setSetupWizardCompleted(completed: Boolean) {
            store.setSetupWizardCompleted(completed)
        }

        override suspend fun setTheme(theme: ThemePreference) {
            store.setTheme(theme)
        }

        override suspend fun setVisualStyle(style: VisualStyle) {
            store.setVisualStyle(style)
        }

        override suspend fun setSchemeStyle(style: ThemeSchemeStyle) {
            store.setSchemeStyle(style)
        }

        override suspend fun setContrastLevel(level: ThemeContrastLevel) {
            store.setContrastLevel(level)
        }

        override suspend fun setPureBlackInDark(enabled: Boolean) {
            store.setPureBlackInDark(enabled)
        }

        override suspend fun setAccent(
            accent: AccentPreference,
            customColor: String?,
        ) {
            store.setAccent(accent, customColor)
        }

        override suspend fun setSystemMonetEnabled(enabled: Boolean) {
            store.setSystemMonetEnabled(enabled)
        }

        override suspend fun setThemedLauncherIconEnabled(enabled: Boolean) {
            store.setThemedLauncherIconEnabled(enabled)
        }

        override suspend fun setHomePreferences(
            pageSize: Int,
            columns: Int,
            multiSelect: Boolean,
            cardAction: HomeCardAction,
            matureContentEnabled: Boolean,
        ) {
            store.setHomePreferences(pageSize, columns, multiSelect, cardAction, matureContentEnabled)
        }

        override suspend fun setHomePaginationMode(mode: HomePaginationMode) {
            store.setHomePaginationMode(mode)
        }

        override suspend fun setHomeSearchFab(enabled: Boolean) {
            store.setHomeSearchFab(enabled)
        }

        override suspend fun setHomeFiltersRemembered(enabled: Boolean) {
            store.setHomeFiltersRemembered(enabled)
        }

        override suspend fun setHomeFiltersSnapshot(snapshot: String) {
            store.setHomeFiltersSnapshot(snapshot)
        }

        override suspend fun setHomeTopInfoVisible(visible: Boolean) {
            store.setHomeTopInfoVisible(visible)
        }

        override suspend fun setHomeBottomBarAutoHide(enabled: Boolean) {
            store.setHomeBottomBarAutoHide(enabled)
        }

        override suspend fun setInteractionHapticsEnabled(enabled: Boolean) {
            store.setInteractionHapticsEnabled(enabled)
        }

        override suspend fun setDiscoverResultsColumns(columns: Int) {
            store.setDiscoverResultsColumns(columns)
        }

        override suspend fun setDownloadPreferences(
            maxConcurrentDownloads: Int,
            chunkDownloadConcurrency: Int,
            proxyUrl: String,
            mediaCacheLimitMb: Int,
        ) {
            store.setDownloadPreferences(maxConcurrentDownloads, chunkDownloadConcurrency, proxyUrl, mediaCacheLimitMb)
        }

        override suspend fun setMpkgConversionPreset(preset: MpkgConversionPreset) {
            store.setMpkgConversionPreset(preset)
        }

        override suspend fun setPreserveAudio(enabled: Boolean) {
            store.setPreserveAudio(enabled)
        }

        override suspend fun setWorkshopSourceCacheEnabled(enabled: Boolean) {
            store.setWorkshopSourceCacheEnabled(enabled)
        }

        override suspend fun setWorkshopSourceCacheBudgetGiB(budgetGiB: Int) {
            store.setWorkshopSourceCacheBudgetGiB(budgetGiB)
        }

        override suspend fun setOnlineStreamCacheLimitMb(limitMb: Int) {
            store.setOnlineStreamCacheLimitMb(limitMb)
        }

        override suspend fun setDownloadProxyEnabled(enabled: Boolean) {
            store.setDownloadProxyEnabled(enabled)
        }

        override suspend fun setDownloadPreferencesAndEnable(
            maxConcurrentDownloads: Int,
            chunkDownloadConcurrency: Int,
            proxyUrl: String,
            mediaCacheLimitMb: Int,
            enable: Boolean,
        ) {
            store.setDownloadPreferencesAndEnable(
                maxConcurrentDownloads,
                chunkDownloadConcurrency,
                proxyUrl,
                mediaCacheLimitMb,
                enable,
            )
        }

        override suspend fun setSteamAccessEnabled(enabled: Boolean) {
            store.setSteamAccessEnabled(enabled)
        }

        override suspend fun setSteamAccessMode(mode: SteamAccessMode) {
            store.setSteamAccessMode(mode)
        }

        override suspend fun setSteamAccessDohEndpoints(
            endpoints: List<String>,
            disabledEndpoints: Set<String>,
        ) {
            store.setSteamAccessDohEndpoints(endpoints, disabledEndpoints)
        }

        override suspend fun setSteamDohCatalogVersion(version: Int) {
            store.setSteamDohCatalogVersion(version)
        }

        override suspend fun setSteamAccessDohEndpointScores(scores: String) {
            store.setSteamAccessDohEndpointScores(scores)
        }

        override suspend fun setSteamAccessHosts(hosts: String) {
            store.setSteamAccessHosts(hosts)
        }

        override suspend fun setSteamApiKey(apiKey: String) {
            steamApiCredentialRepository.setApiKey(apiKey)
        }

        override suspend fun setSteamWorkshopDataSource(source: SteamWorkshopDataSource) {
            store.setSteamWorkshopDataSource(source)
        }

        override suspend fun setOnlineChunkPlaybackEnabled(enabled: Boolean) {
            store.setOnlineChunkPlaybackEnabled(enabled)
        }

        override suspend fun setOutputDirectory(
            treeUri: String,
            label: String,
        ) {
            store.setOutputDirectory(treeUri, label)
        }

        override suspend fun clearOutputDirectory() {
            store.clearOutputDirectory()
        }

        override suspend fun setLocalManagementDirectory(
            treeUri: String,
            label: String,
        ) {
            store.setLocalManagementDirectory(treeUri, label)
        }

        override suspend fun clearLocalManagementDirectory() {
            store.clearLocalManagementDirectory()
        }

        override suspend fun setLocalWallpaperViewMode(mode: LocalWallpaperViewMode) {
            store.setLocalWallpaperViewMode(mode)
        }
    }
