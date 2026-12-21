package com.wallhub.android.data.downloads

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.documentfile.provider.DocumentFile
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.wallhub.android.MainActivity
import com.wallhub.android.R
import com.wallhub.android.core.database.FormalTaskRecordDao
import com.wallhub.android.core.database.FormalTaskRecordEntity
import com.wallhub.android.core.designsystem.canWritePublicDownloadsDirectly
import com.wallhub.android.core.model.DownloadAction
import com.wallhub.android.core.model.DownloadStatus
import com.wallhub.android.core.model.ExportFormat
import com.wallhub.android.core.model.MpkgConversionPreset
import com.wallhub.android.data.diagnostics.DiagnosticSanitizer
import com.wallhub.prototype.mpkg.ConversionPlan
import com.wallhub.prototype.mpkg.ConversionPlanJsonCodec
import com.wallhub.prototype.mpkg.ConversionReportJsonCodec
import com.wallhub.prototype.mpkg.DeviceCapabilityProfile
import com.wallhub.prototype.mpkg.MpkgFormatLimitException
import com.wallhub.prototype.mpkg.MpkgInsufficientSpaceException
import com.wallhub.prototype.mpkg.MpkgPhase
import com.wallhub.prototype.mpkg.MpkgTimingSession
import com.wallhub.prototype.mpkg.measureIfEnabled
import com.wallhub.prototype.mpkg.measureSuspendIfEnabled
import com.wallhub.prototype.mpkg.withCurrentIfEnabled
import com.wallhub.prototype.mpkg.PkgFormatException
import com.wallhub.prototype.mpkg.PkgSourceException
import com.wallhub.prototype.mpkg.ResourceMemoryBudgetException
import com.wallhub.prototype.mpkg.StaleConversionSourceException
import com.wallhub.prototype.mpkg.WorkshopConversionReport
import com.wallhub.android.core.mpkg.CompositionOrientationCompat
import com.wallhub.prototype.mpkg.WorkshopConverter
import com.wallhub.prototype.mpkg.WorkshopKind
import com.wallhub.prototype.mpkg.writeAtomically
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject

internal class FormalWorkshopConversionWorker(
    appContext: Context,
        params: WorkerParameters,
        private val taskDao: FormalTaskRecordDao,
        private val downloadConcurrencyGovernor: DownloadConcurrencyGovernor,
        private val playbackCoordinator: PlaybackDownloadCoordinator,
        private val sourceCacheManager: WorkshopSourceCacheManager,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result =
        withContext(Dispatchers.IO) {
            val taskId = inputData.getString(KEY_TASK_ID) ?: return@withContext Result.failure()
            var task = taskDao.find(taskId) ?: return@withContext Result.failure()
            when (decideConversionWorkerCandidate(task)) {
                ConversionWorkerCandidateDecision.ALREADY_COMMITTED -> {
                    FormalWorkshopConversionCancellation.clear(taskId)
                    return@withContext Result.success()
                }
                ConversionWorkerCandidateDecision.REJECT -> return@withContext Result.failure()
                ConversionWorkerCandidateDecision.RUN -> Unit
            }
            FormalWorkshopConversionCancellation.start(taskId)
            val temporaryDirectory = File(applicationContext.cacheDir, "wallhub-conversion/$taskId")
            if (
                task.status == DownloadStatus.EXPORTING.name ||
                task.exportTransactionState != ExportTransactionState.NONE.name
            ) {
                val recovered = reconcileInterruptedExport(task)
                if (recovered != null) {
                    FormalWorkshopConversionCancellation.clear(taskId)
                    return@withContext recovered
                }
                task = requireNotNull(taskDao.find(taskId))
            }
            val sourceDirectory: File
            try {
                sourceDirectory = task.stagingDirectory
                    ?.let(::File)
                    ?.canonicalFile
                    ?.takeIf(File::isDirectory)
                    ?: error("Download staging files are missing; cannot convert")
                val persistentRoot = File(applicationContext.filesDir, WORKSHOP_STAGING_DIRECTORY_NAME)
                val legacyRoot = File(applicationContext.cacheDir, WORKSHOP_STAGING_DIRECTORY_NAME)
                require(isManagedWorkshopStagingDirectory(persistentRoot, legacyRoot, sourceDirectory)) {
                    "Invalid download staging directory"
                }
            } catch (error: Throwable) {
                try {
                    return@withContext failOrCancelBeforeConversion(
                        taskId = taskId,
                        task = task,
                        sourceDirectory = null,
                        error = error,
                    )
                } finally {
                    FormalWorkshopConversionCancellation.clear(taskId)
                }
            }
            if (task.isCancellationRequested()) {
                temporaryDirectory.deleteRecursively()
                FormalWorkshopConversionCancellation.clear(taskId)
                return@withContext cancelTask(task, sourceDirectory)
            }
            try {
                setForeground(createForegroundInfo())
                task =
                    update(
                        task,
                        status = DownloadStatus.CONVERTING,
                        message = applicationContext.getString(R.string.backend_conversion_progress, task.title),
                    )
                temporaryDirectory.deleteRecursively()
                check(temporaryDirectory.mkdirs() || temporaryDirectory.isDirectory) { "Failed to create conversion temporary directory" }
                val workContext = currentCoroutineContext()
                val checkCancellation = {
                    workContext.ensureActive()
                    FormalWorkshopConversionCancellation.check(taskId)
                }
                val admission =
                    ConversionAdmission.await(taskId) {
                        DownloadDiskReservations.withReservation(
                            destinationDirectory = temporaryDirectory,
                            pendingBytes = estimateConversionDiskBytes(sourceDirectory),
                        ) {
                            playbackCoordinator.awaitBackgroundWorkAllowed()
                            downloadConcurrencyGovernor.withConversionSlot {
                                convert(
                                    task = task,
                                    sourceDirectory = sourceDirectory,
                                    temporaryDirectory = temporaryDirectory,
                                    checkCancellation = checkCancellation,
                                )
                            }
                        }
                    }
                val conversion =
                    when (admission) {
                        is ConversionAdmission.Admitted -> admission.value
                        ConversionAdmission.Cancelled ->
                            return@withContext withContext(NonCancellable) {
                                cancelTask(taskDao.find(taskId) ?: task, sourceDirectory)
                            }
                    }
                check(
                    taskDao.persistConversionReport(
                        task.taskId,
                        task.conversionAttempt,
                        conversion.reportJson,
                    ) == 1,
                ) { "Download task disappeared before its conversion report was persisted" }
                FormalWorkshopConversionCancellation.beginFinalization(taskId)
                withContext(NonCancellable) {
                    task =
                        update(
                            task,
                            status = DownloadStatus.EXPORTING,
                            message =
                                if (task.outputTreeUri.isNullOrBlank()) {
                                    applicationContext.getString(R.string.backend_conversion_exporting_downloads)
                                } else {
                                    applicationContext.getString(R.string.backend_conversion_exporting_selected)
                                },
                        )
                    val transaction =
                        ExportTransaction(
                            state = ExportTransactionState.PREPARED,
                            backupUri =
                                previousPublicOutputForReplacement(
                                    outputTreeUri = task.outputTreeUri,
                                    outputUri = task.outputUri,
                                    hasPublishedOutput = task.hasPublishedConversion(),
                                ),
                            outputName = conversion.outputFile.name,
                            mimeType = conversion.mimeType,
                        )
                    task = update(task, exportTransaction = transaction)
                    val persistTransaction: suspend (ExportTransaction) -> Unit = { next ->
                        task = update(task, exportTransaction = next)
                    }
                    val exportedFile =
                        conversion.timing.measureSuspendIfEnabled(MpkgPhase.EXPORT) {
                            task.outputTreeUri
                                ?.takeIf(String::isNotBlank)
                            ?.let { outputTreeUri ->
                                ExportedFile(
                                    uri =
                                        SafExportGateway.exportFile(
                                            context = applicationContext,
                                            outputTreeUri = Uri.parse(outputTreeUri),
                                            source = conversion.outputFile,
                                            transaction = transaction,
                                            persistTransaction = persistTransaction,
                                        ),
                                    label = applicationContext.getString(R.string.backend_conversion_selected_label),
                                )
                            }
                            ?: PublicDownloadsExportGateway.exportFile(
                                context = applicationContext,
                                source = conversion.outputFile,
                                transaction = transaction,
                                persistTransaction = persistTransaction,
                            )
                        }
                    check(
                        taskDao.commitSuccessfulConversion(
                            taskId = task.taskId,
                            expectedAttempt = task.conversionAttempt,
                            outputUri = exportedFile.uri,
                            outputLabel = exportedFile.label,
                            stagingDirectory = sourceDirectory.absolutePath,
                            message = conversion.message(applicationContext, exportedFile.uri),
                            updatedAt = System.currentTimeMillis(),
                        ) == 1,
                    ) { "Conversion attempt changed before its committed output could be published" }
                    clearCompletedConversionCheckpoint(task)
                    conversion.timing?.let { timing ->
                        android.util.Log.i(TIMING_LOG_TAG, "mpkg ${timing.snapshot().toPrivacySafeLogFields()}")
                    }
                    var completed = requireNotNull(taskDao.find(task.taskId))
                    if (completed.outputTreeUri.isNullOrBlank() && !completed.exportBackupUri.isNullOrBlank()) {
                        PublicDownloadsExportGateway.cleanCommittedBackup(applicationContext, completed.exportTransaction())
                        completed =
                            update(
                                completed,
                                exportTransaction = completed.exportTransaction().copy(backupUri = null),
                            )
                    }
                    // Successful output/report are independent of the private reconversion source cache.
                    sourceCacheManager.retainCompleted(completed.taskId)
                    showCompletionNotification(completed.taskId, conversion.warnings.size)
                    finishExportWithBackupCleanup(completed)
                }
            } catch (error: CancellationException) {
                withContext(NonCancellable) {
                    val userCancelled = FormalWorkshopConversionCancellation.claimCancellation(taskId)
                    val latest = taskDao.find(taskId)
                    if (
                        latest?.isCancellationRequested() == true ||
                        userCancelled
                    ) {
                        cancelTask(latest ?: task, sourceDirectory)
                    } else {
                        throw error
                    }
                }
            } catch (error: Throwable) {
                withContext(NonCancellable) {
                    val userCancelled = FormalWorkshopConversionCancellation.claimCancellation(taskId)
                    val latest = taskDao.find(taskId)
                    if (latest?.isCancellationRequested() == true || userCancelled) {
                        cancelTask(latest ?: task, sourceDirectory)
                    } else if (
                        latest?.status == DownloadStatus.EXPORTING.name &&
                        latest.exportTransactionState != ExportTransactionState.NONE.name
                    ) {
                        settleCaughtExportFailure(latest, error)
                    } else {
                        val failure = classifyConversionFailure(error)
                        if (failure.reasonCode == PROJECT_JSON_SIZE_REASON) {
                            settleProjectJsonSizeDegraded(latest ?: task)
                        } else {
                            fail(task = latest ?: task, failure = failure)
                        }
                    }
                }
            } finally {
                FormalWorkshopConversionCancellation.clear(taskId)
                temporaryDirectory.deleteRecursively()
            }
        }

    private suspend fun finishExportWithBackupCleanup(task: FormalTaskRecordEntity): Result {
        if (task.exportBackupUri.isNullOrBlank()) return Result.success()
        if (shouldRetryExportBackupCleanup(task.exportBackupUri, runAttemptCount)) return Result.retry()
        android.util.Log.w(TIMING_LOG_TAG, "Giving up stale export backup cleanup taskId=${task.taskId}")
        update(task, exportTransaction = task.exportTransaction().copy(backupUri = null))
        return Result.success()
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun settleCaughtExportFailure(
        task: FormalTaskRecordEntity,
        error: Throwable,
    ): Result {
        val transaction = task.exportTransaction()
        if (transaction.state == ExportTransactionState.COMMITTED) return Result.retry()
        val outputName = transaction.outputName
        if (transaction.targetUri?.startsWith("content:") == true && outputName != null) {
            val snapshot =
                if (task.outputTreeUri.isNullOrBlank()) {
                    PublicDownloadsExportGateway.inspect(applicationContext, transaction)
                } else {
                    SafExportGateway.inspect(applicationContext, transaction)
                }
            if (
                decideExportRecovery(transaction.state.name, snapshot, outputName) == ExportRecoveryDecision.PROJECT_COMPLETED
            ) {
                return Result.retry()
            }
        }
        try {
            if (task.outputTreeUri.isNullOrBlank()) {
                PublicDownloadsExportGateway.cleanInterrupted(applicationContext, transaction)
            } else {
                SafExportGateway.cleanInterrupted(applicationContext, transaction)
            }
        } catch (cleanupError: RuntimeException) {
            error.addSuppressed(cleanupError)
            android.util.Log.w(TIMING_LOG_TAG, "Unable to clean failed MPKG export taskId=${task.taskId}", cleanupError)
        }
        val settled = update(task, exportTransaction = ExportTransaction())
        return fail(settled, classifyConversionFailure(error))
    }

    private suspend fun reconcileInterruptedExport(task: FormalTaskRecordEntity): Result? {
        val transaction = task.exportTransaction()
        if (transaction.state == ExportTransactionState.NONE || transaction.outputName == null) {
            return fail(
                task,
                applicationContext.getString(R.string.backend_conversion_previous_interrupted),
            )
        }
        val isSaf = !task.outputTreeUri.isNullOrBlank()
        val snapshot =
            if (isSaf) {
                SafExportGateway.inspect(applicationContext, transaction)
            } else {
                PublicDownloadsExportGateway.inspect(applicationContext, transaction)
            }
        return when (decideExportRecovery(transaction.state.name, snapshot, transaction.outputName)) {
            ExportRecoveryDecision.PROJECT_COMPLETED -> {
                val targetUri = requireNotNull(transaction.targetUri)
                val kindLabel = transaction.outputName.substringAfterLast('.', "MPKG").uppercase(Locale.ROOT)
                val finalizedTransaction =
                    if (isSaf) {
                        SafExportGateway.cleanCommittedBackup(applicationContext, transaction)
                    } else {
                        PublicDownloadsExportGateway.cleanCommittedBackup(applicationContext, transaction)
                        transaction.copy(backupUri = null)
                    }
                val committed = finalizedTransaction.copy(state = ExportTransactionState.COMMITTED)
                val reconciled = update(task, exportTransaction = committed)
                if (requiresRecoveredPublicationCommit(task.status)) {
                    check(
                        taskDao.commitSuccessfulConversion(
                            taskId = task.taskId,
                            expectedAttempt = task.conversionAttempt,
                            outputUri = targetUri,
                            outputLabel =
                                if (isSaf) {
                                    applicationContext.getString(R.string.backend_conversion_selected_label)
                                } else {
                                    PublicDownloadsExportGateway.OUTPUT_LABEL
                                },
                            stagingDirectory = requireNotNull(task.stagingDirectory),
                            message =
                                applicationContext.getString(
                                    R.string.backend_conversion_complete,
                                    kindLabel,
                                    "",
                                    "",
                                    targetUri,
                                ),
                            updatedAt = System.currentTimeMillis(),
                        ) == 1,
                    ) { "Recovered conversion attempt changed before publication" }
                }
                clearCompletedConversionCheckpoint(task)
                sourceCacheManager.retainCompleted(task.taskId)
                finishExportWithBackupCleanup(reconciled)
            }

            ExportRecoveryDecision.CLEAN_AND_RESTART -> {
                if (isSaf) {
                    SafExportGateway.cleanInterrupted(applicationContext, transaction)
                } else {
                    PublicDownloadsExportGateway.cleanInterrupted(applicationContext, transaction)
                }
                update(task, exportTransaction = ExportTransaction())
                null
            }

            ExportRecoveryDecision.FAIL_RECOVERABLY ->
                fail(task, applicationContext.getString(R.string.backend_conversion_previous_interrupted))
        }
    }

    private suspend fun convert(
        task: FormalTaskRecordEntity,
        sourceDirectory: File,
        temporaryDirectory: File,
        checkCancellation: () -> Unit,
    ): ConversionResult {
        val contentHint = task.type.lowercase(Locale.ROOT)
        val targetFormat = task.exportFormat.toExportFormat()
        val detected = WorkshopConverter.detect(sourceDirectory, contentHint)
        return when (targetFormat) {
            ExportFormat.AUTO ->
                convertWithEngine(
                    task = task,
                    sourceDirectory = sourceDirectory,
                    outputFile = File(temporaryDirectory, outputName(task, detected.outputExtension)),
                    contentHint = contentHint,
                    checkCancellation = checkCancellation,
                )

            ExportFormat.MPKG -> {
                require(detected != WorkshopKind.WEB) { "Web wallpapers can only be exported as ZIP archives" }
                convertWithEngine(
                    task = task,
                    sourceDirectory = sourceDirectory,
                    outputFile = File(temporaryDirectory, outputName(task, "mpkg")),
                    contentHint = contentHint,
                    checkCancellation = checkCancellation,
                )
            }

            ExportFormat.ZIP -> {
                val outputFile = File(temporaryDirectory, outputName(task, "zip"))
                writeZip(sourceDirectory, outputFile, checkCancellation)
                ConversionResult(
                    outputFile = outputFile,
                    mimeType = WorkshopExportMimeTypes.ZIP,
                    kindLabel = "ZIP",
                    reportJson = ConversionReportJsonCodec.encode(WorkshopConversionReport(WorkshopKind.WEB, outputFile)),
                )
            }
        }
    }

    private fun estimateConversionDiskBytes(sourceDirectory: File): Long =
        checkedConversionDiskEstimate(
            sourceDirectory.walkTopDown().filter(File::isFile).map { it.length().coerceAtLeast(0L) },
        )

    private suspend fun convertWithEngine(
        task: FormalTaskRecordEntity,
        sourceDirectory: File,
        outputFile: File,
        contentHint: String,
        checkCancellation: () -> Unit,
    ): ConversionResult {
        val timing = if (com.wallhub.android.BuildConfig.DEBUG) MpkgTimingSession() else null
        val kind = WorkshopConverter.detect(sourceDirectory, contentHint)
        val compositionOrientationFix = CompositionOrientationCompat.isEnabled(applicationContext)
        val report =
            if (kind == WorkshopKind.SCENE) {
                val preset = MpkgConversionPreset.fromStableId(task.conversionPreset)
                val planStore = ConversionPlanStore(applicationContext.filesDir)
                val plan = loadStoredPlan(task, preset, planStore)
                executeRegeneratingStalePlan(
                    initialPlan = plan,
                    generate = {
                        WorkshopConverter.plan(
                            inputDir = sourceDirectory,
                            preset = preset,
                            device = DeviceCapabilityProfile(Runtime.getRuntime().maxMemory()),
                            preserveAudio = task.preserveAudio,
                            timing = timing,
                        ).also { generated ->
                            persistPlanReference(task.taskId, generated, planStore)
                            check(taskDao.persistConversionReport(task.taskId, task.conversionAttempt, null) == 1) {
                                "Download task disappeared before its conversion report was cleared"
                            }
                        }
                    },
                    execute = { currentPlan ->
                        val checkpointIdentity = currentPlan.checkpointIdentity(task)
                        val checkpointStore = ConversionCheckpointStore(applicationContext.filesDir)
                        timing.withCurrentIfEnabled {
                            WorkshopConverter.execute(
                                plan = currentPlan,
                                inputDir = sourceDirectory,
                                outputFile = outputFile,
                                contentTypeHint = contentHint,
                                checkCancellation = checkCancellation,
                                resourceCheckpoint = ConversionResourceCheckpointAdapter(checkpointIdentity, checkpointStore, timing),
                                timing = timing,
                                compositionOrientationFix = compositionOrientationFix,
                            )
                        }
                    },
                )
            } else {
                WorkshopConverter.convert(
                    inputDir = sourceDirectory,
                    outputFile = outputFile,
                    contentTypeHint = contentHint,
                    checkCancellation = checkCancellation,
                )
            }
        return ConversionResult(
            outputFile = report.outputFile,
            mimeType = if (report.kind == WorkshopKind.WEB) WorkshopExportMimeTypes.ZIP else WorkshopExportMimeTypes.MPKG,
            kindLabel = report.kind.outputExtension.uppercase(Locale.ROOT),
            convertedTextures = report.convertedTextures,
            copiedTextures = report.copiedTextures,
            warnings = report.warnings,
            reportJson = ConversionReportJsonCodec.encode(report),
            timing = timing,
        )
    }

    private fun ConversionPlan.checkpointIdentity(task: FormalTaskRecordEntity): ConversionCheckpointIdentity {
        val planSha256 = conversionPlanDigest(this)
        return ConversionCheckpointIdentity(
            taskId = task.taskId,
            attempt = task.conversionAttempt,
            planSha256 = planSha256,
            sourceIdentity = "pkg:${sourceIdentity.packageLength}:${sourceIdentity.indexDigest}",
            presetId = presetId,
            preserveAudio = preserveAudio,
            converterVersion = "v6-composition-orientation-fix",
        )
    }

    private suspend fun loadStoredPlan(
        task: FormalTaskRecordEntity,
        preset: MpkgConversionPreset,
        store: ConversionPlanStore,
    ): ConversionPlan? {
        val stored = task.conversionPlanJson ?: return null
        val referenced =
            runCatching { ConversionPlanReference.fromJson(stored) }
                .mapCatching { reference -> store.read(task.taskId, reference) }
                .getOrNull()
        if (referenced != null) {
            return referenced.takeIf {
                it.presetId == preset.stableId && it.preserveAudio == task.preserveAudio
            }
        }
        if (stored.toByteArray(Charsets.UTF_8).size > MAX_LEGACY_INLINE_PLAN_BYTES) return null
        val legacy = runCatching { ConversionPlanJsonCodec.decode(stored) }.getOrNull() ?: return null
        if (legacy.presetId != preset.stableId || legacy.preserveAudio != task.preserveAudio) return null
        persistPlanReference(task.taskId, legacy, store)
        return legacy
    }

    private suspend fun persistPlanReference(
        taskId: String,
        plan: ConversionPlan,
        store: ConversionPlanStore,
    ) {
        val reference = store.write(taskId, plan)
        check(taskDao.persistConversionPlan(taskId, reference.toJson(), plan.version) == 1) {
            "Download task disappeared before its conversion plan was persisted"
        }
    }

    private fun writeZip(
        sourceDirectory: File,
        outputFile: File,
        checkCancellation: () -> Unit,
    ) {
        val root = sourceDirectory.canonicalFile
        writeAtomically(outputFile) { temporaryFile ->
            ZipOutputStream(BufferedOutputStream(FileOutputStream(temporaryFile))).use { output ->
                root
                    .walkTopDown()
                    .filter(File::isFile)
                    .onEach { checkCancellation() }
                    .map { file -> file.canonicalFile }
                    .filter { file -> file.toPath().startsWith(root.toPath()) }
                    .filter { file -> !file.toRelativeString(root).startsWith(".wallhub-download-state") }
                    .sortedBy { file ->
                        root
                            .toPath()
                            .relativize(file.toPath())
                            .toString()
                            .lowercase(Locale.ROOT)
                    }.forEach { file ->
                        checkCancellation()
                        val path =
                            root
                                .toPath()
                                .relativize(file.toPath())
                                .toString()
                                .replace('\\', '/')
                        require(path.isSafeRelativePath()) { "Invalid ZIP file path: $path" }
                        output.putNextEntry(ZipEntry(path))
                        BufferedInputStream(FileInputStream(file)).use { input ->
                            val buffer = ByteArray(COPY_BUFFER_SIZE)
                            while (true) {
                                checkCancellation()
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                            }
                        }
                        output.closeEntry()
                    }
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun clearCompletedConversionCheckpoint(task: FormalTaskRecordEntity) {
        try {
            if (!ConversionCheckpointStore(applicationContext.filesDir).deleteAttempt(task.taskId, task.conversionAttempt)) {
                android.util.Log.w(TIMING_LOG_TAG, "Unable to clear completed conversion checkpoints taskId=${task.taskId}")
                return
            }
            if (taskDao.clearConversionCheckpointReference(task.taskId, task.conversionAttempt) != 1) {
                android.util.Log.w(TIMING_LOG_TAG, "Unable to clear completed checkpoint reference taskId=${task.taskId}")
            }
        } catch (error: RuntimeException) {
            android.util.Log.w(TIMING_LOG_TAG, "Unable to finalize conversion checkpoint cleanup taskId=${task.taskId}", error)
        }
    }

    private suspend fun cancelTask(
        task: FormalTaskRecordEntity,
        sourceDirectory: File?,
    ): Result {
        // A conversion cancellation discards only this attempt's checkpoint reference. The complete retained
        // Workshop source and any previously published output/report remain available for a later reconversion.
        check(ConversionCheckpointStore(applicationContext.filesDir).deleteAttempt(task.taskId, task.conversionAttempt)) {
            "Unable to delete cancelled conversion checkpoints"
        }
        check(taskDao.clearConversionCheckpointReference(task.taskId, task.conversionAttempt) == 1) {
            "Conversion attempt changed before its checkpoint reference could be cleared"
        }
        val keepsPublishedOutput = task.hasPublishedConversion()
        val attemptReport = conversionAttemptReport("cancelled", "user_cancelled")
        check(taskDao.persistConversionReport(task.taskId, task.conversionAttempt, attemptReport) == 1) {
            "Conversion attempt changed before its cancellation report could be persisted"
        }
        update(
            task.copy(conversionReportJson = attemptReport),
            status = settledConversionStatus(keepsPublishedOutput, DownloadStatus.CANCELLED),
            bytesPerSecond = 0L,
            stagingDirectory = sourceDirectory?.absolutePath ?: task.stagingDirectory,
            message = applicationContext.getString(R.string.backend_conversion_cancelled_cleaned),
        )
        check(taskDao.settleConversionCancellation(task.taskId) == 1) {
            "Conversion cancellation intent changed before settlement"
        }
        return Result.success()
    }

    private suspend fun failOrCancelBeforeConversion(
        taskId: String,
        task: FormalTaskRecordEntity,
        sourceDirectory: File?,
        error: Throwable,
    ): Result =
        withContext(NonCancellable) {
            val userCancelled = FormalWorkshopConversionCancellation.claimCancellation(taskId)
            val latest = taskDao.find(taskId)
            if (latest?.isCancellationRequested() == true || userCancelled) {
                cancelTask(latest ?: task, sourceDirectory)
            } else {
                fail(latest ?: task, classifyConversionFailure(error))
            }
        }

    private suspend fun fail(
        task: FormalTaskRecordEntity,
        message: String,
    ): Result = fail(task, ConversionFailure("conversion_failed", message))

    private suspend fun fail(
        task: FormalTaskRecordEntity,
        failure: ConversionFailure,
    ): Result {
        clearFailedConversionCheckpoint(task)
        val attemptReport = conversionAttemptReport("failed", failure.reasonCode, failure.fallbackMessage)
        check(taskDao.persistConversionReport(task.taskId, task.conversionAttempt, attemptReport) == 1) {
            "Conversion attempt changed before its failure report could be persisted"
        }
        update(
            task.copy(conversionReportJson = attemptReport),
            status = settledConversionStatus(task.hasPublishedConversion(), DownloadStatus.FAILED),
            bytesPerSecond = 0L,
            message = conversionFailureMessage(applicationContext, failure.reasonCode),
            failureStage = if (task.status == DownloadStatus.EXPORTING.name) "EXPORT" else "CONVERSION",
            failureType = failure.exceptionType ?: failure.reasonCode,
            failureDetail = DiagnosticSanitizer.sanitizeText(failure.fallbackMessage).take(MAX_FAILURE_DETAIL_LENGTH),
        )
        return Result.success()
    }

    /**
     * Project metadata beyond the defensive read cap cannot be converted to MPKG, but the downloaded
     * originals are intact. Settle as a completed originals-only task with the format switched to ZIP so
     * the download is not marked failed and the export entry produces a ZIP of the preserved originals.
     */
    private suspend fun settleProjectJsonSizeDegraded(task: FormalTaskRecordEntity): Result {
        clearFailedConversionCheckpoint(task)
        taskDao.upsertPreservingExecutionIntent(
            task.copy(
                status = DownloadStatus.COMPLETED.name,
                exportFormat = ExportFormat.ZIP.name,
                message = applicationContext.getString(R.string.backend_conversion_degraded_project_json),
                updatedAt = System.currentTimeMillis(),
            ),
            preserveExportTransaction = false,
        )
        return Result.success()
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun clearFailedConversionCheckpoint(task: FormalTaskRecordEntity) {
        try {
            if (!ConversionCheckpointStore(applicationContext.filesDir).deleteAttempt(task.taskId, task.conversionAttempt)) {
                android.util.Log.w(TIMING_LOG_TAG, "Unable to clear failed conversion checkpoints taskId=${task.taskId}")
                return
            }
            if (taskDao.clearConversionCheckpointReference(task.taskId, task.conversionAttempt) != 1) {
                android.util.Log.w(TIMING_LOG_TAG, "Unable to clear failed checkpoint reference taskId=${task.taskId}")
            }
        } catch (cleanupError: RuntimeException) {
            android.util.Log.w(TIMING_LOG_TAG, "Unable to clean failed conversion checkpoints taskId=${task.taskId}", cleanupError)
        }
    }

    private fun FormalTaskRecordEntity.hasPublishedConversion(): Boolean =
        !outputUri.isNullOrBlank() && !successfulConversionReportJson.isNullOrBlank()

    private fun conversionAttemptReport(
        result: String,
        reasonCode: String,
        detail: String? = null,
    ): String =
        JSONObject()
            .put("version", 2)
            .put("result", result)
            .put("reasonCode", reasonCode)
            .apply { detail?.takeIf(String::isNotBlank)?.let { put("detail", it.take(MAX_FAILURE_DETAIL_LENGTH)) } }
            .toString()

    private suspend fun update(
        previous: FormalTaskRecordEntity,
        status: DownloadStatus = previous.status.toDownloadStatus(),
        downloadedBytes: Long = previous.downloadedBytes,
        bytesPerSecond: Long = previous.bytesPerSecond,
        stagingDirectory: String? = previous.stagingDirectory,
        outputUri: String? = previous.outputUri,
        outputLabel: String? = previous.outputLabel,
        message: String? = previous.message,
        exportTransaction: ExportTransaction = previous.exportTransaction(),
        failureStage: String? = previous.failureStage,
        failureType: String? = previous.failureType,
        failureDetail: String? = previous.failureDetail,
    ): FormalTaskRecordEntity {
        val updated =
            previous.copy(
                status = status.name,
                downloadedBytes = downloadedBytes,
                bytesPerSecond = bytesPerSecond,
                stagingDirectory = stagingDirectory,
                outputUri = outputUri,
                outputLabel = outputLabel,
                message = message,
                failureStage = failureStage,
                failureType = failureType,
                failureDetail = failureDetail,
                exportTransactionState = exportTransaction.state.name,
                exportTargetUri = exportTransaction.targetUri,
                exportBackupUri = exportTransaction.backupUri,
                exportOutputName = exportTransaction.outputName,
                exportMimeType = exportTransaction.mimeType,
                updatedAt = System.currentTimeMillis(),
            )
        return taskDao.upsertPreservingExecutionIntent(updated, preserveExportTransaction = false)
    }

    private fun outputName(
        task: FormalTaskRecordEntity,
        extension: String,
    ): String {
        val title =
            task.title
                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                .trim()
                .take(MAX_OUTPUT_TITLE_LENGTH)
                .ifBlank { "wallhub-${task.workshopId}" }
        return "$title-${task.workshopId}.$extension"
    }

    private fun createForegroundInfo(): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                applicationContext.getString(R.string.backend_conversion_notification_channel),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        val notification =
            NotificationCompat
                .Builder(applicationContext, NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_wallhub_notification)
                .setContentTitle(applicationContext.getString(R.string.backend_conversion_notification_title))
                .setContentText(applicationContext.getString(R.string.backend_conversion_notification_text))
                .setOngoing(true)
                .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    private fun showCompletionNotification(
        taskId: String,
        warningCount: Int,
    ) {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        val pendingIntent =
            PendingIntent.getActivity(
                applicationContext,
                taskId.hashCode(),
                Intent(Intent.ACTION_VIEW, Uri.parse(DOWNLOADS_DEEP_LINK), applicationContext, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val text = completionNotificationText(applicationContext, warningCount)
        val notification =
            NotificationCompat
                .Builder(applicationContext, NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_wallhub_notification)
                .setContentTitle(applicationContext.getString(R.string.backend_conversion_notification_complete_title))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .build()
        manager.notify(completionNotificationId(taskId), notification)
    }

    private data class ConversionResult(
        val outputFile: File,
        val mimeType: String,
        val kindLabel: String,
        val convertedTextures: Int = 0,
        val copiedTextures: Int = 0,
        val warnings: List<String> = emptyList(),
        val reportJson: String,
        val timing: MpkgTimingSession? = null,
    ) {
        fun message(
            context: Context,
            outputUri: String,
        ): String {
            val textureSummary =
                if (convertedTextures > 0 || copiedTextures > 0) {
                    context.getString(R.string.backend_conversion_texture_summary, convertedTextures, copiedTextures)
                } else {
                    ""
                }
            val warningSummary =
                if (warnings.isNotEmpty()) {
                    context.resources.getQuantityString(
                        R.plurals.backend_conversion_warning_summary,
                        warnings.size,
                        warnings.size,
                    )
                } else {
                    ""
                }
            return context.getString(
                R.string.backend_conversion_complete,
                kindLabel,
                textureSummary,
                warningSummary,
                outputUri,
            )
        }
    }

    companion object {
        const val KEY_TASK_ID = "task_id"
        const val UNIQUE_WORK_NAME_PREFIX = "wallhub_formal_conversion_"
        const val WORK_TAG_PREFIX = "wallhub_formal_conversion_"
        private const val NOTIFICATION_CHANNEL_ID = "wallhub_formal_conversion"
        private const val TIMING_LOG_TAG = "WallHubMpkgTiming"
        private const val NOTIFICATION_ID = 4203
        private const val DOWNLOADS_DEEP_LINK = "wallhub://downloads"
        private const val COPY_BUFFER_SIZE = 1024 * 1024
        private const val MAX_OUTPUT_TITLE_LENGTH = 72
        private const val MAX_FAILURE_DETAIL_LENGTH = 4_000
    }
}

private const val PROJECT_JSON_SIZE_REASON = "project_json_size"

internal data class ConversionFailure(
    val reasonCode: String,
    val fallbackMessage: String,
    val exceptionType: String? = null,
)

internal fun classifyConversionFailure(error: Throwable): ConversionFailure {
    val causes = generateSequence(error) { it.cause }.take(8).toList()
    val diagnostic = downloadFailureDiagnostic(DownloadStatus.CONVERTING.name, error)
    val budgetFailure = causes.filterIsInstance<ResourceMemoryBudgetException>().firstOrNull()
    if (budgetFailure != null) {
        return ConversionFailure(
            "memory_budget",
            "${budgetFailure.diagnostic()}\n" + causes.joinToString(" <- ") { it.javaClass.simpleName },
            diagnostic.type,
        )
    }
    val reasonCode =
        when {
            causes.any { it is MpkgFormatLimitException } -> "format_limit"
            causes.any { it is MpkgInsufficientSpaceException } -> "physical_disk"
            causes.any { it is InsufficientDestinationSpaceException } -> "physical_disk"
            causes.any { it is PkgFormatException } -> "scene_package_invalid"
            causes.any { it is PkgSourceException } -> "source_container_invalid"
            causes.any { it is StaleConversionSourceException } -> "conversion_failed"
            causes.any { it is ProjectJsonSizeLimitException } -> PROJECT_JSON_SIZE_REASON
            causes.any { throwable ->
                throwable is IllegalArgumentException || throwable is IllegalStateException
            } -> "project_invalid"
            else -> "conversion_failed"
        }
    return ConversionFailure(reasonCode, diagnostic.detail, diagnostic.type)
}

private fun conversionFailureMessage(
    context: Context,
    reasonCode: String,
): String =
    when (reasonCode) {
        "memory_budget" -> context.getString(R.string.backend_conversion_failure_memory_budget)
        "format_limit" -> context.getString(R.string.backend_conversion_failure_format_limit)
        "physical_disk" -> context.getString(R.string.backend_conversion_failure_physical_disk)
        "scene_package_invalid" -> context.getString(R.string.backend_conversion_failure_scene_package)
        "source_container_invalid" -> context.getString(R.string.backend_conversion_failure_source_container)
        "project_invalid" -> context.getString(R.string.backend_conversion_failure_project)
        PROJECT_JSON_SIZE_REASON -> context.getString(R.string.backend_conversion_degraded_project_json)
        else -> context.getString(R.string.backend_conversion_failure_generic)
    }

private fun completionNotificationText(
    context: Context,
    warningCount: Int,
): String =
    if (warningCount > 0) {
        context.resources.getQuantityString(
            R.plurals.backend_conversion_notification_complete_with_warnings,
            warningCount,
            warningCount,
        )
    } else {
        context.getString(R.string.backend_conversion_notification_complete)
    }

private fun completionNotificationId(taskId: String): Int = 0x57000000 xor taskId.hashCode()

private fun previousPublicOutputForReplacement(
    outputTreeUri: String?,
    outputUri: String?,
    hasPublishedOutput: Boolean,
): String? = outputUri?.takeIf { outputTreeUri.isNullOrBlank() && hasPublishedOutput }

private fun settledConversionStatus(
    hasPublishedOutput: Boolean,
    firstAttemptTerminalStatus: DownloadStatus,
): DownloadStatus = if (hasPublishedOutput) DownloadStatus.COMPLETED else firstAttemptTerminalStatus

internal enum class ConversionWorkerCandidateDecision {
    RUN,
    ALREADY_COMMITTED,
    REJECT,
}

internal fun requiresRecoveredPublicationCommit(status: String): Boolean = status != DownloadStatus.COMPLETED.name

internal fun decideConversionWorkerCandidate(task: FormalTaskRecordEntity): ConversionWorkerCandidateDecision =
    when {
        task.status == DownloadStatus.COMPLETED.name &&
            task.exportTransactionState == ExportTransactionState.COMMITTED.name &&
            task.exportBackupUri.isNullOrBlank() -> ConversionWorkerCandidateDecision.ALREADY_COMMITTED
        task.status == DownloadStatus.COMPLETED.name && !task.exportBackupUri.isNullOrBlank() ->
            ConversionWorkerCandidateDecision.RUN
        task.status in setOf(DownloadStatus.CONVERTING.name, DownloadStatus.EXPORTING.name) &&
            task.conversionAttempt >= task.lastSuccessfulAttempt -> ConversionWorkerCandidateDecision.RUN
        else -> ConversionWorkerCandidateDecision.REJECT
    }

internal data class ExportedFile(
    val uri: String,
    val label: String,
)

internal object SafExportGateway {
    private const val COPY_BUFFER_SIZE = 1024 * 1024

    suspend fun exportFile(
        context: Context,
        outputTreeUri: Uri,
        source: File,
        transaction: ExportTransaction,
        persistTransaction: suspend (ExportTransaction) -> Unit,
    ): String {
        val outputName = requireNotNull(transaction.outputName)
        val mimeType = requireNotNull(transaction.mimeType)
        val root =
            DocumentFile.fromTreeUri(context, outputTreeUri)
                ?: error("Failed to access the selected export directory")
        val previous = root.findFile(outputName)
        val target =
            root.createFile(mimeType, ".wallhub-${UUID.randomUUID()}.tmp")
                ?: error("Failed to create an output file in the selected directory")
        var durable =
            transaction.copy(
                state = ExportTransactionState.WRITING,
                targetUri = target.uri.toString(),
            )
        persistTransaction(durable)
        try {
            context.contentResolver.openOutputStream(target.uri, "w")?.use { output ->
                BufferedInputStream(FileInputStream(source)).use { input ->
                    input.copyTo(output, bufferSize = COPY_BUFFER_SIZE)
                }
            } ?: error("Failed to write the export file")
            if (previous != null) {
                durable = durable.copy(backupUri = previous.uri.toString())
                persistTransaction(durable)
                check(previous.renameTo(".wallhub-backup-${UUID.randomUUID()}.tmp")) {
                    "Failed to prepare the existing file for replacement in the selected directory"
                }
            }
            check(target.renameTo(outputName)) { "Failed to replace the file in the selected directory" }
            durable = durable.copy(state = ExportTransactionState.COMMITTED)
            persistTransaction(durable)
            // Publication is already durable. Keep the persisted backup URI for restart cleanup if
            // this provider cannot remove the old document immediately.
            if (previous != null && previous.delete()) {
                durable = durable.copy(backupUri = null)
                persistTransaction(durable)
            }
            return target.uri.toString()
        } catch (error: Throwable) {
            if (target.name == outputName) throw error
            target.delete()
            val restored =
                durable.backupUri?.let { backupUri ->
                    val backup = DocumentFile.fromSingleUri(context, Uri.parse(backupUri))
                    backup != null && (backup.name == outputName || backup.renameTo(outputName))
                } ?: true
            persistTransaction(durable.afterRollback(restored))
            if (!restored) {
                throw IllegalStateException(
                    "Failed to restore the previous export; backup remains at ${durable.backupUri}",
                    error,
                )
            }
            throw error
        }
    }

    fun cleanCommittedBackup(
        context: Context,
        transaction: ExportTransaction,
    ): ExportTransaction {
        val backupUri = transaction.backupUri ?: return transaction
        val backup = DocumentFile.fromSingleUri(context, Uri.parse(backupUri))
        val removed = backup == null || !backup.exists() || backup.delete()
        return if (removed) transaction.copy(backupUri = null) else transaction
    }

    fun inspect(
        context: Context,
        transaction: ExportTransaction,
    ): ExportArtifactSnapshot {
        val target = transaction.targetUri?.let { DocumentFile.fromSingleUri(context, Uri.parse(it)) }
        return ExportArtifactSnapshot(
            exists = target?.exists() == true,
            isPending = null,
            displayName = target?.name,
        )
    }

    fun cleanInterrupted(
        context: Context,
        transaction: ExportTransaction,
    ) {
        transaction.targetUri
            ?.let { DocumentFile.fromSingleUri(context, Uri.parse(it)) }
            ?.takeIf { it.name != transaction.outputName }
            ?.let { target ->
                check(!target.exists() || target.delete()) {
                    "Failed to remove interrupted export; temporary document remains at ${target.uri}"
                }
            }
        transaction.backupUri?.let { backupUri ->
            val outputName = requireNotNull(transaction.outputName)
            val backup = DocumentFile.fromSingleUri(context, Uri.parse(backupUri))
            check(backup != null && (backup.name == outputName || backup.renameTo(outputName))) {
                "Failed to restore the previous export; backup remains at $backupUri"
            }
        }
    }
}

internal object PublicDownloadsExportGateway {
    private const val DIRECTORY_NAME = "WallHub"
    internal const val OUTPUT_LABEL = "Download/WallHub"

    suspend fun exportFile(
        context: Context,
        source: File,
        transaction: ExportTransaction,
        persistTransaction: suspend (ExportTransaction) -> Unit,
    ): ExportedFile =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !context.canWritePublicDownloadsDirectly()) {
            exportWithMediaStore(context, source, transaction, persistTransaction)
        } else {
            exportWithDirectStorage(context, source, transaction, persistTransaction)
        }

    @RequiresApi(Build.VERSION_CODES.Q)
    private suspend fun exportWithMediaStore(
        context: Context,
        source: File,
        transaction: ExportTransaction,
        persistTransaction: suspend (ExportTransaction) -> Unit,
    ): ExportedFile {
        val outputName = requireNotNull(transaction.outputName)
        val mimeType = requireNotNull(transaction.mimeType)
        val values =
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, outputName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$DIRECTORY_NAME/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        val resolver = context.contentResolver
        val targetUri =
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Failed to create an export file in $OUTPUT_LABEL")
        var durable = transaction.copy(state = ExportTransactionState.WRITING, targetUri = targetUri.toString())
        persistTransaction(durable)
        try {
            resolver.openOutputStream(targetUri, "w")?.use { output ->
                BufferedInputStream(FileInputStream(source)).use { input ->
                    input.copyTo(output, bufferSize = COPY_BUFFER_SIZE)
                }
            } ?: error("Failed to write to $OUTPUT_LABEL")
            check(
                resolver.update(
                    targetUri,
                    ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                    null,
                    null,
                ) == 1,
            ) { "Failed to publish the export in $OUTPUT_LABEL" }
            durable = durable.copy(state = ExportTransactionState.COMMITTED)
            persistTransaction(durable)
            return ExportedFile(targetUri.toString(), OUTPUT_LABEL)
        } catch (error: Throwable) {
            resolver.delete(targetUri, null, null)
            throw error
        }
    }

    @SuppressLint("UsableSpace")
    private suspend fun exportWithDirectStorage(
        context: Context,
        source: File,
        transaction: ExportTransaction,
        persistTransaction: suspend (ExportTransaction) -> Unit,
    ): ExportedFile {
        val outputName = requireNotNull(transaction.outputName)
        val mimeType = requireNotNull(transaction.mimeType)
        check(context.canWritePublicDownloadsDirectly()) {
            "Storage access is required to export to $OUTPUT_LABEL; grant it and try again"
        }
        val directory = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), DIRECTORY_NAME)
        check(directory.exists() || directory.mkdirs()) { "Failed to create $OUTPUT_LABEL" }
        requireDirectExportSpace(source.length(), directory.usableSpace)
        val target = File(directory, outputName)
        val targetUri = Uri.fromFile(target)
        persistTransaction(transaction.copy(state = ExportTransactionState.WRITING, targetUri = targetUri.toString()))
        writeAtomically(target) { temporaryFile ->
            BufferedOutputStream(FileOutputStream(temporaryFile)).use { output ->
                BufferedInputStream(FileInputStream(source)).use { input -> input.copyTo(output, bufferSize = COPY_BUFFER_SIZE) }
            }
        }
        persistTransaction(transaction.copy(state = ExportTransactionState.COMMITTED, targetUri = targetUri.toString()))
        MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(mimeType), null)
        return ExportedFile(targetUri.toString(), OUTPUT_LABEL)
    }

    fun inspect(
        context: Context,
        transaction: ExportTransaction,
    ): ExportArtifactSnapshot {
        val targetUri = transaction.targetUri ?: return ExportArtifactSnapshot(false, null, null)
        if (!targetUri.startsWith("content:")) {
            val file = Uri.parse(targetUri).path?.let(::File)
            return ExportArtifactSnapshot(
                exists = transaction.state == ExportTransactionState.COMMITTED && file?.isFile == true,
                isPending = null,
                displayName = file?.name,
            )
        }
        return runCatching {
            context.contentResolver.query(
                Uri.parse(targetUri),
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.IS_PENDING),
                null,
                null,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use ExportArtifactSnapshot(false, null, null)
                ExportArtifactSnapshot(
                    exists = true,
                    isPending = cursor.getInt(1) != 0,
                    displayName = cursor.getString(0),
                )
            } ?: ExportArtifactSnapshot(false, null, null)
        }.getOrDefault(ExportArtifactSnapshot(false, null, null))
    }

    fun cleanCommittedBackup(
        context: Context,
        transaction: ExportTransaction,
    ) {
        val backupUri = transaction.backupUri ?: return
        if (backupUri == transaction.targetUri) return
        if (backupUri.startsWith("content:")) {
            check(context.contentResolver.delete(Uri.parse(backupUri), null, null) >= 0) {
                "Failed to remove the previous export from $OUTPUT_LABEL"
            }
            val targetUri = requireNotNull(transaction.targetUri) { "Committed export target is missing" }
            if (!targetUri.startsWith("content:")) return
            val canonicalName = requireNotNull(transaction.outputName) { "Committed export name is missing" }
            check(
                context.contentResolver.update(
                    Uri.parse(targetUri),
                    ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, canonicalName) },
                    null,
                    null,
                ) == 1,
            ) { "Failed to restore the canonical export name in $OUTPUT_LABEL" }
        } else {
            Uri.parse(backupUri).path?.let(::File)?.let { file -> check(!file.exists() || file.delete()) }
        }
    }

    fun cleanInterrupted(
        context: Context,
        transaction: ExportTransaction,
    ) {
        val targetUri = transaction.targetUri ?: return
        if (targetUri.startsWith("content:")) {
            context.contentResolver.delete(Uri.parse(targetUri), null, null)
        } else if (shouldDeleteInterruptedPublicTarget(transaction)) {
            Uri.parse(targetUri).path?.let(::File)?.delete()
        }
    }

    private const val COPY_BUFFER_SIZE = 1024 * 1024
}

internal fun shouldRetryExportBackupCleanup(
    backupUri: String?,
    runAttemptCount: Int,
): Boolean = !backupUri.isNullOrBlank() && runAttemptCount < MAX_EXPORT_BACKUP_CLEANUP_ATTEMPTS

internal fun shouldDeleteInterruptedPublicTarget(transaction: ExportTransaction): Boolean =
    transaction.state != ExportTransactionState.COMMITTED &&
        transaction.targetUri != null &&
        transaction.targetUri != transaction.backupUri &&
        !transaction.targetUri.startsWith("content:")

private fun String.isSafeRelativePath(): Boolean =
    isNotBlank() &&
        !startsWith('/') &&
        !contains("../") &&
        !contains("..\\") &&
        this != "." &&
        this != ".."

private fun String.toDownloadStatus(): DownloadStatus =
    enumValues<DownloadStatus>()
        .firstOrNull { it.name == this }
        ?: DownloadStatus.FAILED

private fun String.toExportFormat(): ExportFormat =
    enumValues<ExportFormat>()
        .firstOrNull { it.name == this }
        ?: ExportFormat.AUTO

private fun FormalTaskRecordEntity.isCancellationRequested(): Boolean =
    desiredIntent == DownloadAction.CANCEL.name

internal object WorkshopExportMimeTypes {
    const val MPKG = "application/vnd.mpkg"
    const val ZIP = "application/zip"
}

internal enum class ExportTransactionState {
    NONE,
    PREPARED,
    WRITING,
    COMMITTED,
}

internal data class ExportTransaction(
    val state: ExportTransactionState = ExportTransactionState.NONE,
    val targetUri: String? = null,
    val backupUri: String? = null,
    val outputName: String? = null,
    val mimeType: String? = null,
) {
    fun afterRollback(restoredBackup: Boolean): ExportTransaction =
        if (restoredBackup) ExportTransaction() else this
}

internal data class ExportArtifactSnapshot(
    val exists: Boolean,
    val isPending: Boolean?,
    val displayName: String?,
)

internal enum class ExportRecoveryDecision {
    PROJECT_COMPLETED,
    CLEAN_AND_RESTART,
    FAIL_RECOVERABLY,
}

internal fun decideExportRecovery(
    transactionState: String,
    target: ExportArtifactSnapshot,
    expectedOutputName: String,
): ExportRecoveryDecision {
    val state = runCatching { ExportTransactionState.valueOf(transactionState) }.getOrDefault(ExportTransactionState.NONE)
    if (
        target.exists &&
        target.isPending != true &&
        (target.displayName == expectedOutputName ||
            (target.isPending == false && state in setOf(ExportTransactionState.WRITING, ExportTransactionState.COMMITTED)))
    ) {
        return ExportRecoveryDecision.PROJECT_COMPLETED
    }
    if (state == ExportTransactionState.PREPARED || state == ExportTransactionState.WRITING || state == ExportTransactionState.COMMITTED) {
        return ExportRecoveryDecision.CLEAN_AND_RESTART
    }
    return ExportRecoveryDecision.FAIL_RECOVERABLY
}

internal inline fun <T> executeRegeneratingStalePlan(
    initialPlan: ConversionPlan?,
    generate: () -> ConversionPlan,
    execute: (ConversionPlan) -> T,
): T {
    var plan = initialPlan
    var regenerated = false
    while (true) {
        val currentPlan = plan ?: generate()
        try {
            return execute(currentPlan)
        } catch (stale: StaleConversionSourceException) {
            if (regenerated) throw stale
            regenerated = true
            plan = null
        }
    }
}

private fun FormalTaskRecordEntity.exportTransaction(): ExportTransaction =
    ExportTransaction(
        state = runCatching { ExportTransactionState.valueOf(exportTransactionState) }.getOrDefault(ExportTransactionState.NONE),
        targetUri = exportTargetUri,
        backupUri = exportBackupUri,
        outputName = exportOutputName,
        mimeType = exportMimeType,
    )

@SuppressLint("UsableSpace")
internal fun requireDirectExportSpace(
    outputBytes: Long,
    usableBytes: Long,
) {
    require(outputBytes >= 0L) { "Export output size is negative" }
    require(usableBytes >= 0L) { "Export usable space is negative" }
    val reserve =
        maxOf(MIN_EXPORT_SPACE_RESERVE_BYTES, outputBytes / 20L)
            .coerceAtMost(MAX_EXPORT_SPACE_RESERVE_BYTES)
    val required =
        try {
            Math.addExact(outputBytes, reserve)
        } catch (_: ArithmeticException) {
            throw MpkgInsufficientSpaceException("Export output size exceeds supported storage accounting")
        }
    if (usableBytes < required) {
        throw MpkgInsufficientSpaceException(
            "Insufficient space for MPKG export: need $required bytes but only $usableBytes bytes are usable",
        )
    }
}

private fun checkedConversionDiskEstimate(lengths: Sequence<Long>): Long {
    val total =
        lengths.fold(0L) { accumulated, length ->
            require(length >= 0L) { "Negative workshop content length" }
            try {
                Math.addExact(accumulated, length)
            } catch (_: ArithmeticException) {
                throw IllegalArgumentException("Workshop conversion disk estimate overflow")
            }
        }
    return try {
        Math.multiplyExact(total, CONVERSION_DISK_MULTIPLIER)
    } catch (_: ArithmeticException) {
        throw IllegalArgumentException("Workshop conversion disk estimate overflow")
    }
}

private const val MAX_LEGACY_INLINE_PLAN_BYTES = 128 * 1024
private const val CONVERSION_DISK_MULTIPLIER = 2L
private const val MIN_EXPORT_SPACE_RESERVE_BYTES = 64L * 1024L * 1024L
private const val MAX_EXPORT_SPACE_RESERVE_BYTES = 512L * 1024L * 1024L
private const val MAX_EXPORT_BACKUP_CLEANUP_ATTEMPTS = 3
