package com.wallhub.android.data.steam

import com.wallhub.android.core.model.DiagnosticEvent
import com.wallhub.android.core.model.DiagnosticRepository
import com.wallhub.android.core.model.SteamSessionPhase
import com.wallhub.android.data.security.EncryptedStringReadResult
import com.wallhub.android.data.security.EncryptedStringStore
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The maintenance grace contract: one failed tick must not cost the signed-in state on its own.
 *
 * A device reading showed a brief CM transport blip landing on a single maintenance tick, and the backend
 * retired the whole authenticated generation and published RESTORABLE within that one tick - a visible
 * sign-out for a connection that recovered on its own seconds later. These tests pin the new behaviour:
 * one in-place reconnect from the retained token first, a grace tick, and retirement only after a second
 * confirmed failure.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SteamSessionMaintenanceGraceTest {
    private val maintenanceIntervalMs = 2_000L

    @Test
    fun `single maintenance transport failure with successful reconnect stays signed in`() =
        runTest {
            val readiness = GraceReadiness(generation = 1L, ready = true)
            val session = GraceSession(authorizationGeneration = 5L)
            val platform = GracePlatform(session)
            val backend = graceBackend(platform, readiness)

            backend.restorePersistedSession()
            runCurrent()
            assertEquals(SteamSessionPhase.SIGNED_IN, backend.session.value.phase)

            // One tick: maintain throws a transport blip, the state reads disconnected, and the in-place
            // reconnect from the retained token lands authenticated.
            session.maintainFailure = IOException("CM transport failed")
            session.state = SteamContentSdkSessionState.DISCONNECTED
            session.reconnectLandsAuthenticated = true
            advanceTimeBy(maintenanceIntervalMs)
            runCurrent()

            assertEquals(1, session.reconnectCalls)
            assertEquals(SteamSessionPhase.SIGNED_IN, backend.session.value.phase)
            assertEquals(0, platform.restoreCalls)
        }

    @Test
    fun `reconnect success never publishes signed-out or restorable`() =
        runTest {
            val readiness = GraceReadiness(generation = 1L, ready = true)
            val session = GraceSession(authorizationGeneration = 5L)
            val platform = GracePlatform(session)
            val backend = graceBackend(platform, readiness)

            backend.restorePersistedSession()
            runCurrent()

            session.maintainFailure = IOException("CM transport failed")
            session.state = SteamContentSdkSessionState.DISCONNECTED
            session.reconnectLandsAuthenticated = true
            advanceTimeBy(maintenanceIntervalMs * 2)
            runCurrent()

            val phase = backend.session.value.phase
            assertTrue(phase == SteamSessionPhase.SIGNED_IN, "expected SIGNED_IN, got $phase")
            assertTrue(session.reconnectCalls >= 1)
        }

    @Test
    fun `two consecutive confirmed failures retire and schedule recovery`() =
        runTest {
            val readiness = GraceReadiness(generation = 1L, ready = true)
            val session = GraceSession(authorizationGeneration = 5L)
            val platform = GracePlatform(session)
            val backend = graceBackend(platform, readiness)

            backend.restorePersistedSession()
            runCurrent()
            assertEquals(SteamSessionPhase.SIGNED_IN, backend.session.value.phase)

            session.maintainFailure = IOException("CM transport failed")
            session.state = SteamContentSdkSessionState.DISCONNECTED
            session.reconnectLandsAuthenticated = false

            // First failure: grace only, still signed in.
            advanceTimeBy(maintenanceIntervalMs)
            runCurrent()
            assertEquals(SteamSessionPhase.SIGNED_IN, backend.session.value.phase)
            assertEquals(1, session.reconnectCalls)

            // Second confirmed failure: retire, publish RESTORABLE, schedule the bounded replacement.
            advanceTimeBy(maintenanceIntervalMs)
            runCurrent()
            assertEquals(SteamSessionPhase.RESTORABLE, backend.session.value.phase)
            assertTrue(backend.session.value.hasStoredSession)

            // The scheduled replacement replays the stored credential and signs back in.
            advanceTimeBy(1_500L)
            runCurrent()
            assertEquals(SteamSessionPhase.SIGNED_IN, backend.session.value.phase)
            // The first restore plus the scheduled replacement replay: exactly two credential replays.
            assertEquals(2, session.restoreCalls)
        }

    @Test
    fun `grace resets after a healthy tick so two isolated blips do not retire`() =
        runTest {
            val readiness = GraceReadiness(generation = 1L, ready = true)
            val session = GraceSession(authorizationGeneration = 5L)
            val platform = GracePlatform(session)
            val backend = graceBackend(platform, readiness)

            backend.restorePersistedSession()
            runCurrent()

            // Blip one, reconnect fails: grace tick, no retirement.
            session.maintainFailure = IOException("CM transport failed")
            session.state = SteamContentSdkSessionState.DISCONNECTED
            session.reconnectLandsAuthenticated = false
            advanceTimeBy(maintenanceIntervalMs)
            runCurrent()
            assertEquals(SteamSessionPhase.SIGNED_IN, backend.session.value.phase)

            // A healthy tick clears the streak.
            session.maintainFailure = null
            session.state = SteamContentSdkSessionState.AUTHENTICATED
            advanceTimeBy(maintenanceIntervalMs)
            runCurrent()
            assertEquals(SteamSessionPhase.SIGNED_IN, backend.session.value.phase)

            // Blip two alone must not retire either: the streak restarted.
            session.maintainFailure = IOException("CM transport failed")
            session.state = SteamContentSdkSessionState.DISCONNECTED
            advanceTimeBy(maintenanceIntervalMs)
            runCurrent()
            assertEquals(SteamSessionPhase.SIGNED_IN, backend.session.value.phase)
            assertEquals(SteamSessionPhase.SIGNED_IN, backend.session.value.phase)
        }

    @Test
    fun `user login supersedes a pending recovery from the retired generation`() =
        runTest {
            val readiness = GraceReadiness(generation = 1L, ready = true)
            val session = GraceSession(authorizationGeneration = 5L)
            val platform = GracePlatform(session)
            val backend = graceBackend(platform, readiness)

            backend.restorePersistedSession()
            runCurrent()

            // Fail twice with reconnect unavailable: the generation is retired and a replacement is planned.
            session.maintainFailure = IOException("CM transport failed")
            session.state = SteamContentSdkSessionState.DISCONNECTED
            session.reconnectLandsAuthenticated = false
            advanceTimeBy(maintenanceIntervalMs * 2)
            runCurrent()
            assertEquals(SteamSessionPhase.RESTORABLE, backend.session.value.phase)

            // The user signs in herself before the delayed plan fires; the plan must not replay over it.
            backend.login("second-account", "password")
            runCurrent()
            assertEquals(SteamSessionPhase.SIGNED_IN, backend.session.value.phase)
            assertEquals("second-account", backend.session.value.accountName)

            advanceTimeBy(5_000L)
            runCurrent()
            assertEquals(SteamSessionPhase.SIGNED_IN, backend.session.value.phase)
            assertEquals("second-account", backend.session.value.accountName)
            // Only the very first restore replayed the credential; the cancelled replacement plan never did.
            assertEquals(1, session.restoreCalls)
        }

    // ------------------------------------------------------------------
    // Fakes
    // ------------------------------------------------------------------

    private fun kotlinx.coroutines.test.TestScope.graceBackend(
        platform: GracePlatform,
        readiness: GraceReadiness,
    ): SteamContentSdkSessionBackend =
        SteamContentSdkSessionBackend(
            platform = platform,
            credentialStore =
                EncryptedSteamCredentialStore(
                    GraceStringStore(
                        encodeSteamCredential(PersistedSteamCredential("account", "refresh-token")),
                    ),
                ),
            messages = GraceMessages,
            diagnostics = GraceDiagnostics,
            scope = backgroundScope,
            admissionStore = GraceAdmissionStore,
            maintenanceIntervalMs = maintenanceIntervalMs,
            networkReadiness = readiness,
        )
}

private class GraceReadiness(
    generation: Long,
    ready: Boolean,
) : SteamSessionNetworkReadinessSource {
    private val mutableState = MutableStateFlow(SteamSessionNetworkReadiness(generation, ready))
    override val state = mutableState
}

private data object GracePreparedRoute : SteamContentSdkPreparedRoute

private class GracePlatform(
    var session: GraceSession,
) : SteamContentSdkPlatform {
    var restoreCalls = 0
    var openCalls = 0

    override suspend fun prepareLiveRoute(): SteamContentSdkPreparedRoute = GracePreparedRoute

    override suspend fun openPrepared(route: SteamContentSdkPreparedRoute): SteamContentSdkPlatformSession {
        openCalls += 1
        return session
    }

    override suspend fun open(): SteamContentSdkPlatformSession {
        openCalls += 1
        return GraceSession(authorizationGeneration = 6L).apply {
            state = SteamContentSdkSessionState.AUTHENTICATED
        }
    }

    override suspend fun openWithLiveCandidates(): SteamContentSdkPlatformSession = session
}

private class GraceSession(
    private val authorizationGeneration: Long,
) : SteamContentSdkPlatformSession {
    var state = SteamContentSdkSessionState.AUTHENTICATED
    var maintainFailure: Throwable? = null
    var reconnectLandsAuthenticated = false
    var reconnectCalls = 0

    override fun authorizationGeneration(): Long = authorizationGeneration

    override fun supportsAccountLogon(): Boolean = true
    override fun supportsRestore(): Boolean = true
    override fun state(): SteamContentSdkSessionState = state

    override fun pollEvent(timeoutMs: Int): SteamContentSdkSessionEvent? = null

    override fun maintain(autoReconnect: Boolean): SteamContentSdkMaintenance {
        maintainFailure?.let { throw it }
        return SteamContentSdkMaintenance(SteamContentSdkMaintenanceStep.IDLE)
    }

    override fun pump(): SteamContentSdkPump = SteamContentSdkPump(SteamContentSdkPumpOutcome.IDLE)

    override fun reconnect(): SteamContentSdkReconnect {
        reconnectCalls += 1
        if (reconnectLandsAuthenticated) {
            state = SteamContentSdkSessionState.AUTHENTICATED
            return SteamContentSdkReconnect()
        }
        return SteamContentSdkReconnect(failure = SteamContentSdkSessionFailure.NETWORK)
    }

    override fun accountProfile(): SteamContentSdkAccountProfile? = null
    override fun guardChoices(): Long = 0L
    override fun chooseGuard(choice: Int) = Unit
    override fun challengeId(): ByteArray? = null
    override fun refreshToken(): ByteArray = "refresh-token".toByteArray()
    override fun lastError(): String? = null

    override fun beginAccountLogon(accountName: String, password: ByteArray) {
        state = SteamContentSdkSessionState.AUTHENTICATED
    }

    var restoreCalls = 0

    override fun restore(accountName: String, refreshToken: ByteArray) {
        restoreCalls += 1
        state = SteamContentSdkSessionState.AUTHENTICATED
    }

    override fun respondToChallenge(challengeId: ByteArray, answer: ByteArray) = Unit
    override fun logout() = Unit
    override fun close() = Unit
}

private class GraceStringStore(
    initial: String?,
) : EncryptedStringStore {
    private var value = initial
    override fun read(): EncryptedStringReadResult =
        value?.let(EncryptedStringReadResult::Value) ?: EncryptedStringReadResult.Missing
    override fun write(value: String) { this.value = value }
    override fun clear() { value = null }
}

private data object GraceAdmissionStore : SteamAccountAdmissionStore {
    private var limited = false
    override fun readLimited(): Boolean = limited
    override fun writeLimited(limited: Boolean) { this.limited = limited }
}

private data object GraceDiagnostics : DiagnosticRepository {
    override suspend fun record(event: DiagnosticEvent) = Unit
    override suspend fun readRecent(limit: Int): List<DiagnosticEvent> = emptyList()
    override suspend fun exportRedactedText(): String = ""
    override suspend fun clear() = Unit
}

private data object GraceMessages : SteamContentSdkSessionMessages {
    override val restoringSession = "restoring"
    override val connecting = "connecting"
    override val requestingLogin = "requesting"
    override val enterCredentials = "enter credentials"
    override val checkingLoginMethod = "checking"
    override val enterEmailCode = "email code"
    override val enterMobileCode = "mobile code"
    override val confirmMobile = "confirm"
    override val codeSubmitted = "submitted"
    override val signedIn = "signed in"
    override val signedInNotSaved = "signed in not saved"
    override val signedOut = "signed out"
    override val signOutIncomplete = "sign out incomplete"
    override val credentialsExpired = "expired"
    override val sessionStorageUnavailable = "storage unavailable"
    override val restoreFailed = "restore failed"
    override val loginTimeout = "login timeout"
    override val unavailable = "unavailable"
    override val authRejected = "rejected"
    override val credentialsInvalid = "credentials invalid"
    override val guardCodeInvalid = "guard code invalid"
    override val sdkCapabilityUnsupported = "sdk capability unsupported"
    override val internalFailure = "internal failure"
    override val networkFailed = "network failed"
    override val challengeUnsupported = "challenge unsupported"
    override val noGuardRequest = "no guard"
    override val noManualLogin = "no manual login"
}