package com.wallhub.android.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wallhub.android.R
import java.io.File

private const val APK_MIME_TYPE = "application/vnd.android.package-archive"

/**
 * Blocking secondary dialog for a newer GitHub release. It is composed once at the app root, so any screen can be
 * interrupted; the dialog renders the release notes as markdown and auto-launches the installer after a verified
 * download.
 */
@Composable
fun AppUpdatePrompt(viewModel: AppUpdatePromptViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pendingInstallPath by rememberSaveable { mutableStateOf<String?>(null) }
    val failureMessage = stringResource(R.string.settings_error_unknown_sources_permission)

    val unknownSourcesLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.StartActivityForResult(),
        ) {
            val path = pendingInstallPath
            pendingInstallPath = null
            if (path != null && context.packageManager.canRequestPackageInstalls()) {
                runCatching { launchInstaller(context, path) }.onFailure {
                    Toast.makeText(context, failureMessage, Toast.LENGTH_LONG).show()
                }
            }
        }

    LaunchedEffect(state.downloadedApkPath) {
        val path = state.downloadedApkPath ?: return@LaunchedEffect
        if (!context.packageManager.canRequestPackageInstalls()) {
            pendingInstallPath = path
            runCatching {
                unknownSourcesLauncher.launch(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${context.packageName}"),
                    ),
                )
            }.onFailure {
                Toast.makeText(context, failureMessage, Toast.LENGTH_LONG).show()
            }
        } else {
            runCatching { launchInstaller(context, path) }
                .onFailure { Toast.makeText(context, failureMessage, Toast.LENGTH_LONG).show() }
        }
        viewModel.onInstallLaunched()
    }

    if (!state.visible) return
    val release = state.release ?: return

    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
        ) {
            Column(modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp)) {
                Text(
                    text = stringResource(R.string.app_update_prompt_title, release.versionName),
                    style = MaterialTheme.typography.headlineSmall,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text =
                        stringResource(
                            R.string.app_update_prompt_current,
                            viewModel.installedVersionName,
                        ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                ) {
                    ReleaseNotesMarkdown(text = release.notes)
                }
                if (state.downloading) {
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(
                        progress = { state.progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text =
                            stringResource(
                                R.string.app_update_prompt_downloading,
                                (state.progress * 100).toInt(),
                            ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (state.failed) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.settings_error_download_release_apk),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = viewModel::dismissOnce,
                        enabled = !state.downloading,
                    ) {
                        Text(stringResource(R.string.app_update_prompt_ignore_once))
                    }
                    TextButton(
                        onClick = viewModel::ignoreVersion,
                        enabled = !state.downloading,
                    ) {
                        Text(stringResource(R.string.app_update_prompt_ignore_version))
                    }
                    Button(
                        onClick = viewModel::download,
                        enabled = !state.downloading && state.downloadedApkPath == null,
                    ) {
                        Text(stringResource(R.string.app_update_prompt_download))
                    }
                }
            }
        }
    }
}

private fun launchInstaller(
    context: Context,
    path: String,
) {
    val apk = File(path)
    check(apk.isFile) { "Verified release APK is missing" }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
    val intent =
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    context.startActivity(intent)
}
