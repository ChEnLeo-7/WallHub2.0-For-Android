package com.wallhub.android.core.database

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.wallhub.android.core.model.effectiveDownloadProxyUrl
import com.wallhub.android.core.model.isSupportedDownloadProxyUrl
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 代理保存与启用的原子单编辑语义：地址与启用状态同事务写入，消除并发读取旧地址的时序缺口。 */
@OptIn(ExperimentalCoroutinesApi::class)
class AppPreferencesStoreProxyAtomicTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `valid address with enable turns proxy on and trims stored url`() =
        runTest {
            val store = newStore("atomic-on.preferences_pb")

            store.setDownloadPreferencesAndEnable(
                maxConcurrentDownloads = 4,
                chunkDownloadConcurrency = 8,
                proxyUrl = "  socks5://127.0.0.1:1080  ",
                mediaCacheLimitMb = 512,
                enable = true,
            )

            val restored = store.preferences.first()
            assertEquals("socks5://127.0.0.1:1080", restored.downloadProxyUrl)
            assertTrue(restored.downloadProxyEnabled)
        }

    @Test
    fun `invalid address with enable keeps intent on but url unusable`() =
        runTest {
            val store = newStore("atomic-invalid.preferences_pb")

            store.setDownloadPreferencesAndEnable(
                maxConcurrentDownloads = 4,
                chunkDownloadConcurrency = 8,
                proxyUrl = "not-a-url",
                mediaCacheLimitMb = 512,
                enable = true,
            )

            val restored = store.preferences.first()
            // 用户所选语义：无效地址下保存+启用不持久化 true，实际启用态保持关。
            assertFalse(restored.downloadProxyEnabled)
            assertFalse(isSupportedDownloadProxyUrl(restored.downloadProxyUrl))
            assertNull(effectiveDownloadProxyUrl(restored.downloadProxyEnabled, restored.downloadProxyUrl))
        }

    @Test
    fun `valid address without enable keeps proxy off`() =
        runTest {
            val store = newStore("atomic-off.preferences_pb")

            store.setDownloadPreferencesAndEnable(
                maxConcurrentDownloads = 4,
                chunkDownloadConcurrency = 8,
                proxyUrl = "socks5://127.0.0.1:1080",
                mediaCacheLimitMb = 512,
                enable = false,
            )

            val restored = store.preferences.first()
            assertTrue(isSupportedDownloadProxyUrl(restored.downloadProxyUrl))
            assertFalse(restored.downloadProxyEnabled)
        }

    @Test
    fun `legacy enable write with empty saved address keeps intent on without routing`() =
        runTest {
            val store = newStore("legacy-empty.preferences_pb")

            store.setDownloadProxyEnabled(true)

            val restored = store.preferences.first()
            // 空地址下开关点击不持久化启用态。
            assertFalse(restored.downloadProxyEnabled)
            assertNull(effectiveDownloadProxyUrl(restored.downloadProxyEnabled, restored.downloadProxyUrl))
        }

    private fun TestScope.newStore(fileName: String): AppPreferencesStore {
        val file = File(temporaryFolder.root, fileName)
        val dataStore = PreferenceDataStoreFactory.create(scope = backgroundScope, produceFile = { file })
        return AppPreferencesStore(dataStore)
    }
}