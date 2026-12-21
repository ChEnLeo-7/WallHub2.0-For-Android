package com.wallhub.android.feature.home

import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import coil.Coil
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.DataSource
import coil.intercept.Interceptor
import coil.request.ImageResult
import coil.request.SuccessResult
import com.android.resources.Density
import com.wallhub.android.core.designsystem.WallHubTheme
import com.wallhub.android.core.model.HomeCardAction
import com.wallhub.android.core.model.SubscriptionState
import com.wallhub.android.core.model.ThemePreference
import com.wallhub.android.core.model.WorkshopSummary
import com.wallhub.android.core.model.WorkshopType
import java.net.URI
import kotlinx.coroutines.delay
import org.junit.Rule
import org.junit.Test

/**
 * 首页订阅态转换动效 GIF（单卡片示例，0.5 倍慢放）。
 *
 * 与 [HomeSubscribeStatePreviewTest] 使用同一台模拟设备（1440x3168 @ 560dpi）渲染真实首页界面，
 * 只保留一张示例卡片（单列布局），并给它配上真实创意工坊封面：录制前先同步下载封面图，再向 Coil 的
 * 单例加载器安装一个本地拦截器直接返回该封面（layoutlib 环境里 Coil 的挂起 execute 桥无法恢复，
 * 拦截器路径则完全不走协程交接），这样第一帧起封面就在，不会出现占位暗块，也不依赖录制期间联网。
 * 虚拟时钟先停留一小段展示未订阅态，随后翻到
 * 已订阅态，按钮形变（底色、描边、图标、文字交叉淡化）与封面角标淡入按真实动效时长播放。
 * 以 50fps 录制 1.4 秒虚拟时间共 71 帧（虚拟帧间隔 20 毫秒），GIF 按每帧 40 毫秒播放
 * （恰为虚拟间隔的两倍），整体即精确的 0.5 倍慢放。产物为 APNG（Paparazzi 的 videos 报告目录），
 * 转 GIF 时用 setpts=2*PTS 把每帧时长翻倍即可。
 */
class HomeSubscribeTransitionGifTest {

    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig(
            screenWidth = 1440,
            screenHeight = 3168,
            xdpi = 560,
            ydpi = 560,
            density = Density.XXHIGH,
            locale = "zh-rCN",
        ),
        useDeviceResolution = true,
    )

    @Test
    fun subscribeStateMorph() {
        // layoutlib only pumps the main looper inside the frame loop, so Coil's suspend execute()
        // bridge can never resume here (it hangs instead). Download the real cover up front and
        // serve it through a local, non-suspending interceptor installed on Coil's singleton loader
        // instead: the card's cover request then resolves from memory on the very first frame,
        // with no network and no coroutine hand-off involved.
        val cover = downloadCover()
        Coil.setImageLoader(
            ImageLoaderFactory {
                ImageLoader.Builder(paparazzi.context)
                    .components { add(LocalCoverInterceptor(cover)) }
                    .build()
            },
        )

        paparazzi.gif(
            name = "subscribe-state-morph",
            end = 1400L,
            fps = 50,
        ) {
            var subscribed by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                // Hold the unsubscribed state for the first frames so the "before" is visible,
                // then flip; the morph and badge fades play from here.
                delay(360)
                subscribed = true
            }
            WallHubTheme(preference = ThemePreference.DARK) {
                HomeScreen(
                    state = HomeUiState(
                        items =
                            listOf(
                                sampleItem.copy(
                                    subscriptionState =
                                        if (subscribed) {
                                            SubscriptionState.SUBSCRIBED
                                        } else {
                                            SubscriptionState.NOT_SUBSCRIBED
                                        },
                                ),
                            ),
                        cardAction = HomeCardAction.SUBSCRIBE,
                        viewMode = HomeViewMode.GRID,
                        columns = 1,
                        isInitialLoading = false,
                        totalCount = 1,
                        totalPages = 1,
                        hasNextPage = false,
                    ),
                    onAction = {},
                )
            }
        }
    }

    private fun downloadCover(): Drawable {
        val bytes = URI(COVER_FETCH_URL).toURL().openStream().use { it.readBytes() }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        requireNotNull(bitmap) { "Failed to decode the cover from $COVER_FETCH_URL" }
        return BitmapDrawable(paparazzi.context.resources, bitmap)
    }

    /** Hands the pre-downloaded cover out for any request aimed at the sample item's CDN URL. */
    private class LocalCoverInterceptor(private val cover: Drawable) : Interceptor {
        override suspend fun intercept(chain: Interceptor.Chain): ImageResult =
            if (chain.request.data.toString().startsWith(COVER_PREVIEW_URL)) {
                SuccessResult(cover, chain.request, DataSource.MEMORY)
            } else {
                chain.proceed(chain.request)
            }
    }

    private companion object {

        // Real Wallpaper Engine workshop item 884307090; the CDN serves the resized cover the card asks for.
        const val COVER_PREVIEW_URL =
            "https://images.steamusercontent.com/ugc/1848171366529177079/D2ADB7FF006F8DCA73EC5CDAA200FB0C48132605/"

        // A bigger resize bucket than the card's own 384px request so the full-bleed single-column
        // cover stays sharp; the interceptor hands this bitmap out regardless of requested size.
        const val COVER_FETCH_URL =
            "$COVER_PREVIEW_URL?imw=1280&imh=1280&ima=fit&impolicy=Letterbox"

        val sampleItem =
            WorkshopSummary(
                id = 884307090L,
                title = "Perfect Wallpaper-完美壁纸【落樱粒子+多风格动态音频响应+自定义+幻灯片+视频壁纸】-steam独此一家",
                author = "来杀我呀~",
                type = WorkshopType.WEB,
                tags = listOf("Wallpaper", "Web", "Audio responsive", "Relaxing", "Approved"),
                subscriptions = 9277949L,
                favorites = 471091L,
                views = 1209875L,
                fileSizeBytes = 669459522L,
                previewUrl = COVER_PREVIEW_URL,
                subscriptionState = SubscriptionState.NOT_SUBSCRIBED,
            )
    }
}