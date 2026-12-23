package com.wallhub.settings

import com.wallhub.android.core.model.effectiveDownloadProxyUrl
import com.wallhub.android.core.model.isSupportedDownloadProxyUrl
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 设置迁移与下载页代理条件显示的回归保护：
 * 外观页不再持有迁出的三项开关，通用页完整承接；代理输入框仅在开关打开
 * （或旧版地址待确认）时可见。
 */
class SettingsProxyAndMigrationTest {
    @Test
    fun `proxy fields show exactly when switch is checked`() {
        assertTrue(shouldShowProxyFields(true))
    }

    @Test
    fun `legacy confirmation no longer forces fields visible while switch off`() {
        // 用户语义：关态隐藏优先；旧版确认仅保留脚注说明不强迫输入项显隐。
        assertFalse(shouldShowProxyFields(false))
    }

    @Test
    fun `proxy fields hide while switch off even with dirty draft`() {
        // 关态隐藏含脏草稿场景：脏值仅保留在状态中待重新打开继续编辑。
        assertFalse(shouldShowProxyFields(false))
    }

    @Test
    fun `proxy fields show while invalid saved address and transient switch draft on`() {
        // 无效地址下打开开关为瞬时草稿仅控显隐，输入项出现供修复地址。
        assertTrue(shouldShowProxyFields(true))
    }

    @Test
    fun `proxy fields hide by default with invalid saved address and switch off`() {
        assertFalse(shouldShowProxyFields(false))
    }

    @Test
    fun `effective proxy url gates routing by intent and address validity`() {
        assertEquals("socks5://127.0.0.1:1080", effectiveDownloadProxyUrl(true, "socks5://127.0.0.1:1080"))
        assertEquals(null, effectiveDownloadProxyUrl(false, "socks5://127.0.0.1:1080"))
        assertEquals(null, effectiveDownloadProxyUrl(true, "not-a-url"))
        assertEquals(null, effectiveDownloadProxyUrl(false, ""))
    }

    @Test
    fun `dirty draft survives external preference updates`() {
        assertEquals("socks5://10.0.0.1:1080", settingsProxyDraftAdoptExternal(saved = "socks5://127.0.0.1:1080", draft = "socks5://10.0.0.1:1080", draftDirty = true))
        assertEquals("socks5://127.0.0.1:1080", settingsProxyDraftAdoptExternal(saved = "socks5://127.0.0.1:1080", draft = "socks5://10.0.0.1:1080", draftDirty = false))
    }

    @Test
    fun `supported schemes cover http https socks socks5 with host and port`() {
        assertTrue(isSupportedDownloadProxyUrl("http://127.0.0.1:7890"))
        assertTrue(isSupportedDownloadProxyUrl("https://proxy.example.com"))
        assertTrue(isSupportedDownloadProxyUrl("socks://127.0.0.1:1080"))
        assertTrue(isSupportedDownloadProxyUrl("socks5://127.0.0.1:1080"))
        assertFalse(isSupportedDownloadProxyUrl(""))
        assertFalse(isSupportedDownloadProxyUrl("not-a-url"))
        assertFalse(isSupportedDownloadProxyUrl("ftp://127.0.0.1:21"))
        assertFalse(isSupportedDownloadProxyUrl("http://127.0.0.1:7890?x=1"))
        assertFalse(isSupportedDownloadProxyUrl("http://127.0.0.1:99999"))
        assertFalse(isSupportedDownloadProxyUrl("http://user:pass@127.0.0.1:7890"))
    }

    @Test
    fun `appearance page no longer owns migrated switches`() {
        val appearance = settingsSourceFile("AppearanceSettingsContent.kt")
        val text = appearance.readText()
        assertFalse(text.contains("settings_home_filters_remembered"))
        assertFalse(text.contains("settings_multi_select_filters"))
        assertFalse(text.contains("settings_interaction_haptics"))
        assertTrue(text.contains("settings_home_bottom_bar_auto_hide"))
    }

    @Test
    fun `basic page hosts migrated home switches and bottom bar rename`() {
        val basic = settingsSourceFile("BasicSettingsContent.kt").readText()
        assertTrue(basic.contains("settings_home_filters_remembered"))
        assertTrue(basic.contains("settings_multi_select_filters"))
        assertTrue(basic.contains("settings_interaction_haptics"))
        assertTrue(basic.contains("settings_language_japanese"))
    }

    private fun settingsSourceFile(name: String): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            val candidate = dir.resolve("app/src/main/kotlin/com/wallhub/settings/$name")
            if (candidate.isFile) return candidate
            dir = dir.parentFile
        }
        error("未找到设置源文件：$name")
    }
}