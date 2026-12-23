package com.wallhub.android.app

import com.wallhub.android.core.model.AppLanguage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 应用语言扩展回归：新增日语必须能映射到真实 Locale 标签并完整回读。 */
class AppLanguageLocaleTest {
    @Test
    fun `japanese maps to ja locale tag`() {
        assertEquals("ja", AppLanguage.JAPANESE.toLocaleList().toLanguageTags())
    }

    @Test
    fun `existing languages keep their locale tags`() {
        assertEquals("", AppLanguage.SYSTEM.toLocaleList().toLanguageTags())
        assertEquals("zh-CN", AppLanguage.SIMPLIFIED_CHINESE.toLocaleList().toLanguageTags())
        assertEquals("en", AppLanguage.ENGLISH.toLocaleList().toLanguageTags())
    }

    @Test
    fun `every enum value resolves to a non-empty locale except system`() {
        AppLanguage.entries.forEach { language ->
            val tags = language.toLocaleList().toLanguageTags()
            if (language == AppLanguage.SYSTEM) {
                assertEquals("", tags)
            } else {
                assertTrue(tags.isNotBlank(), "$language 缺少 Locale 映射")
            }
        }
    }
}