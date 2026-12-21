package com.wallhub.android.feature.quickaction

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.imageLoader
import com.wallhub.android.R
import com.wallhub.android.core.designsystem.localizedTitle
import com.wallhub.android.core.model.WorkshopSummary
import com.wallhub.android.feature.home.homeWorkshopCoverRequest
import com.wallhub.android.feature.home.steamPreviewImageUrl
import kotlinx.coroutines.launch

/**
 * The single long-press quick sheet shared by home, library and discover: one square cover, the
 * title and the project id (both copyable) and one primary action, download cover. Home, library
 * and discover all render through this component so the sheet never forks per entry; the cover
 * save flow and its result feedback live here once.
 */
internal object WorkshopQuickSheet {

    @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
    @Composable
    fun Scaffold(onDismiss: () -> Unit, content: @Composable () -> Unit) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val scope = rememberCoroutineScope()
        val dismissSheet: () -> Unit = {
            scope.launch {
                runCatching { sheetState.hide() }
                onDismiss()
            }
        }
        ModalBottomSheet(
            onDismissRequest = dismissSheet,
            sheetState = sheetState,
            // 自绘同尺寸小白条（32×4dp），避免默认组件的隐藏触控区撑高把手区；
            // 上下留白压缩后顶部高度略大于底部留白
            dragHandle = {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .width(32.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(MaterialTheme.colorScheme.onSurfaceVariant),
                    )
                }
            },
            content = { content() },
        )
    }

    @Composable
    fun Content(
        item: WorkshopSummary,
        coverSizePx: Int,
        onCopyText: (String, Int) -> Unit,
        modifier: Modifier = Modifier,
    ) {
        val context = LocalContext.current
        var saving by remember { mutableStateOf(false) }
        BoxWithConstraints(
            modifier =
                modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight),
                contentPadding = PaddingValues(start = 24.dp, top = 2.dp, end = 24.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    AsyncImage(
                        model = homeWorkshopCoverRequest(context, item.previewUrl.orEmpty(), coverSizePx),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(24.dp)),
                    )
                }
                item {
                    // 标题与项目 ID 均支持点击复制
                    val title = item.localizedTitle()
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier =
                            Modifier
                                .clip(MaterialTheme.shapes.small)
                                .clickable {
                                    onCopyText(title, R.string.home_title_copied)
                                },
                    )
                }
                item {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = stringResource(R.string.home_project_id),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = item.id.toString(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier =
                                Modifier
                                    .clip(MaterialTheme.shapes.small)
                                    .clickable {
                                        onCopyText(item.id.toString(), R.string.home_project_id_copied)
                                    },
                        )
                    }
                }
                item {
                    CoverDownloadButton(
                        item = item,
                        saving = saving,
                        onSavingChanged = { saving = it },
                    )
                }
            }
        }
    }
}

@Composable
fun rememberQuickSheetCopyFeedback(): (String, Int) -> Unit {
    val context = LocalContext.current
    return { text, messageRes ->
        runCatching {
            val clipboard =
                context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("wallhub", text))
        }
        showToastOnce(context, context.getString(messageRes))
    }
}

/** Square cover request size matching the full-width sheet cover (24dp padding each side). */
@Composable
fun rememberQuickSheetCoverSizePx(): Int {
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    return remember(configuration.screenWidthDp, density) {
        with(density) { (configuration.screenWidthDp - 48).coerceAtLeast(1).dp.roundToPx() }
    }
}

/**
 * 仅保留一个动作的封面下载按钮：按下即时反馈（涟漪 + 按压缩放），点击后异步保存，
 * 不阻塞界面；保存走系统相册（MediaStore），不进入应用内下载队列。
 */
@Composable
private fun CoverDownloadButton(
    item: WorkshopSummary,
    saving: Boolean,
    onSavingChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val savedMessage = stringResource(R.string.home_cover_saved_to_gallery)
    val failedMessage = stringResource(R.string.home_cover_save_failed)
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = tween(durationMillis = 120),
        label = "coverDownloadPress",
    )
    Button(
        onClick = {
            scope.launch {
                onSavingChanged(true)
                val saved = saveCoverToGallery(context, item.previewUrl.orEmpty(), item.id)
                onSavingChanged(false)
                showToastOnce(context, if (saved) savedMessage else failedMessage)
            }
        },
        enabled = !saving,
        interactionSource = interactionSource,
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp).scale(pressScale),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    ) {
        Icon(Icons.Outlined.Download, null, Modifier.size(18.dp))
        Spacer(Modifier.size(8.dp))
        Text(stringResource(R.string.home_download_cover))
    }
}

private const val COVER_SAVE_TARGET_PX = 2048

/** 单条短提示：展示约 1 秒后主动收起。 */
internal fun showToastOnce(context: Context, message: String) {
    val toast = android.widget.Toast.makeText(context.applicationContext, message, android.widget.Toast.LENGTH_SHORT)
    toast.show()
    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ toast.cancel() }, 1_000L)
}

/** 将封面以高质量图保存到系统相册；返回是否成功。 */
private suspend fun saveCoverToGallery(context: Context, previewUrl: String, itemId: Long): Boolean {
    if (previewUrl.isBlank()) return false
    return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val result =
                context.imageLoader.execute(
                    coil.request.ImageRequest
                        .Builder(context.applicationContext)
                        .data(steamPreviewImageUrl(previewUrl, COVER_SAVE_TARGET_PX))
                        .allowHardware(false)
                        .build(),
                )
            val drawable = result.drawable ?: return@runCatching false
            val bitmap =
                (drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                    ?: run {
                        val created =
                            android.graphics.Bitmap.createBitmap(
                                drawable.intrinsicWidth.coerceAtLeast(1),
                                drawable.intrinsicHeight.coerceAtLeast(1),
                                android.graphics.Bitmap.Config.ARGB_8888,
                            )
                        drawable.draw(android.graphics.Canvas(created))
                        created
                    }
            val resolver = context.contentResolver
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "wallhub_cover_$itemId.jpg")
                put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, android.os.Environment.DIRECTORY_PICTURES + "/WallHub")
                    put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching false
            resolver.openOutputStream(uri)?.use { stream ->
                check(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, stream)) { "cover compress failed" }
            } ?: return@runCatching false
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                resolver.update(
                    uri,
                    android.content.ContentValues().apply { put(android.provider.MediaStore.Images.Media.IS_PENDING, 0) },
                    null,
                    null,
                )
            }
            true
        }.getOrDefault(false)
    }
}