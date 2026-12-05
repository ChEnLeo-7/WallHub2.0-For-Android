package com.wallhub.android.app

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wallhub.android.core.model.AppReleaseInfo
import com.wallhub.android.core.model.AppUpdateRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

/**
 * One update prompt per app launch: checks GitHub silently, then surfaces a blocking secondary dialog only when a
 * newer release exists and the user has not skipped that version.
 */
@HiltViewModel
class AppUpdatePromptViewModel
    @Inject
    internal constructor(
        @ApplicationContext context: Context,
        private val appUpdateRepository: AppUpdateRepository,
    ) : ViewModel() {
        data class UiState(
            val visible: Boolean = false,
            val release: AppReleaseInfo? = null,
            val downloading: Boolean = false,
            val downloadedBytes: Long = 0L,
            val totalBytes: Long = 0L,
            val downloadedApkPath: String? = null,
            val failed: Boolean = false,
        ) {
            val progress: Float
                get() =
                    if (totalBytes > 0L) {
                        (downloadedBytes.toDouble() / totalBytes.toDouble()).coerceIn(0.0, 1.0).toFloat()
                    } else {
                        0f
                    }
        }

        private val preferences =
            context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
        val installedVersionName: String = appUpdateRepository.installedAppInfo.versionName
        private val mutableState = MutableStateFlow(UiState())
        val state: StateFlow<UiState> = mutableState.asStateFlow()
        private var checkJob: Job? = null
        private var downloadJob: Job? = null

        init {
            if (STARTUP_CHECK.compareAndSet(false, true)) {
                checkSilently()
            }
        }

        private fun checkSilently() {
            checkJob?.cancel()
            checkJob =
                viewModelScope.launch {
                    runCatching { appUpdateRepository.latestRelease() }
                        .onSuccess { release ->
                            if (
                                release != null &&
                                release.isNewer &&
                                release.versionName != ignoredVersion()
                            ) {
                                mutableState.value =
                                    UiState(
                                        visible = true,
                                        release = release,
                                        totalBytes = release.assetSizeBytes,
                                    )
                            }
                        }
                }
        }

        private fun ignoredVersion(): String? = preferences.getString(KEY_IGNORED_VERSION, null)

        fun dismissOnce() {
            if (mutableState.value.downloading) return
            mutableState.update { it.copy(visible = false) }
        }

        fun ignoreVersion() {
            val release = mutableState.value.release ?: return
            if (mutableState.value.downloading) return
            preferences.edit().putString(KEY_IGNORED_VERSION, release.versionName).apply()
            mutableState.update { it.copy(visible = false) }
        }

        fun download() {
            val release = mutableState.value.release ?: return
            if (mutableState.value.downloading || mutableState.value.downloadedApkPath != null) return
            mutableState.update {
                it.copy(
                    downloading = true,
                    failed = false,
                    downloadedBytes = 0L,
                    totalBytes = release.assetSizeBytes,
                )
            }
            downloadJob =
                viewModelScope.launch {
                    try {
                        val path =
                            appUpdateRepository.downloadRelease(release) { downloaded, total ->
                                mutableState.update { current ->
                                    if (current.downloading) {
                                        current.copy(downloadedBytes = downloaded, totalBytes = total)
                                    } else {
                                        current
                                    }
                                }
                            }
                        mutableState.update {
                            it.copy(
                                downloading = false,
                                downloadedBytes = release.assetSizeBytes,
                                totalBytes = release.assetSizeBytes,
                                downloadedApkPath = path,
                            )
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Throwable) {
                        mutableState.update { it.copy(downloading = false, failed = true) }
                    }
                }
        }

        fun onInstallLaunched() {
            mutableState.update { it.copy(visible = false) }
        }

        override fun onCleared() {
            downloadJob?.cancel()
            checkJob?.cancel()
            super.onCleared()
        }

        private companion object {
            const val PREFERENCES_NAME = "wallhub_app_update_prompt"
            const val KEY_IGNORED_VERSION = "ignored_version"
            val STARTUP_CHECK = AtomicBoolean(false)
        }
    }
