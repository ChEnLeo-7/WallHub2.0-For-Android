package com.wallhub.android.feature.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import coil.Coil
import coil.ImageLoader
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.Fetcher
import coil.fetch.FetchResult
import coil.request.Options
import java.io.File
import javax.imageio.ImageIO

/** 预览封面样例：marker 为 Steam UGC 地址中的唯一段，fileName 为 fixtures 目录下的下载件。 */
internal data class HomeCoverFixture(val marker: String, val fileName: String)

/** 从当前工作目录逐级向上定位封面样例图，不依赖测试工作目录约定。 */
internal fun locateHomeFixture(fileName: String): File {
    val relative = "src/testFocused/fixtures/$fileName"
    val tried = mutableListOf<File>()
    var dir: File? = File("").absoluteFile
    while (dir != null) {
        tried += dir
        val candidate = dir.resolve(relative)
        if (candidate.isFile) return candidate
        dir = dir.parentFile
    }
    error("封面样例图未找到：$fileName，已尝试目录：$tried")
}

/** 先用 JDK ImageIO 解码（原生支持渐进式 JPEG），转基线 PNG 后交 Android 解码；再失败则手动拷贝像素兜底。 */
internal fun loadHomeCoverBitmap(fileName: String): Bitmap {
    val fixture = locateHomeFixture(fileName)
    val bufferedImage = checkNotNull(ImageIO.read(fixture)) { "ImageIO 解码失败：$fixture" }
    val baseline = File.createTempFile("wallhub-cover", ".png").apply { deleteOnExit() }
    ImageIO.write(bufferedImage, "png", baseline)
    BitmapFactory.decodeFile(baseline.absolutePath)?.let { return it }
    val width = bufferedImage.width
    val height = bufferedImage.height
    val argb = IntArray(width * height)
    bufferedImage.getRGB(0, 0, width, height, argb, 0, width)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    bitmap.setPixels(argb, 0, width, 0, 0, width, height)
    return bitmap
}

/** 对命中真实封面地址的请求返回对应样例图。 */
internal class HomeFixtureFetcher(
    private val drawable: android.graphics.drawable.Drawable,
) : Fetcher {
    override suspend fun fetch(): FetchResult = DrawableResult(drawable, false, DataSource.MEMORY)
}

/** 为预览安装固定封面取数器：JVM 渲染无网络，封面一律来自本地下载件。 */
internal fun installHomeFixtureCoverLoader(context: Context, fixtures: List<HomeCoverFixture>) {
    val bitmaps = fixtures.associateWith { entry -> loadHomeCoverBitmap(entry.fileName) }
    val covers =
        fixtures.associateWith { entry ->
            BitmapDrawable(context.resources, bitmaps.getValue(entry))
        }
    val imageLoader =
        ImageLoader.Builder(context)
            .components {
                add(
                    object : Fetcher.Factory<Any> {
                        override fun create(data: Any, options: Options, imageLoader: ImageLoader): Fetcher? {
                            // 取数器收到的是映射后的数据对象，统一用其文本形态匹配
                            val text = data.toString()
                            val matched = fixtures.firstOrNull { text.contains(it.marker) } ?: return null
                            return HomeFixtureFetcher(covers.getValue(matched))
                        }
                    },
                )
            }
            .build()
    // 无头预览里异步取数赶不上静态渲染帧：把各尺寸档位的最终请求地址预填进内存缓存，
    // 组合期间同步命中，封面与真实加载路径一样经 Coil 管线显示。
    imageLoader.memoryCache?.let { cache ->
        fixtures.forEach { entry ->
            val base = "https://images.steamusercontent.com/ugc/${entry.marker}/preview.jpg"
            listOf(128, 256, 384).forEach { bucket ->
                cache.set(
                    coil.memory.MemoryCache.Key("$base?imw=$bucket&imh=$bucket&ima=fit&impolicy=Letterbox"),
                    coil.memory.MemoryCache.Value(bitmaps.getValue(entry)),
                )
            }
        }
    }
    Coil.setImageLoader(imageLoader)
}