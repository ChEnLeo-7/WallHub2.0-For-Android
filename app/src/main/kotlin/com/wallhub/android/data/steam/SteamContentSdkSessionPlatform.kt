package com.wallhub.android.data.steam

import android.util.Log
import com.wallhub.android.core.model.SteamSessionPhase
import java.util.concurrent.atomic.AtomicLong
import io.steamcontent.sdk.ChallengeField
import io.steamcontent.sdk.ChallengeKind
import io.steamcontent.sdk.PlayerProfileField
import io.steamcontent.sdk.SessionCapabilityBits
import io.steamcontent.sdk.SessionEventKind
import io.steamcontent.sdk.SessionFailure
import io.steamcontent.sdk.SessionMaintenanceStep
import io.steamcontent.sdk.SessionPumpOutcome
import io.steamcontent.sdk.SessionState
import io.steamcontent.sdk.SteamSession
import java.io.Closeable

/**
 * The SDK session states this app understands.
 *
 * The SDK reports a bare ordinal; this app owns a named value so no ordinal crosses a boundary untyped.
 * [UNKNOWN] is the total mapping's value for an ordinal this build does not know.
 */
internal enum class SteamContentSdkSessionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    AUTHENTICATING,
    AUTHENTICATED,
    RECONNECTING,
    CLOSED,
    UNKNOWN,
}

/** The SDK challenge kinds this app understands, with [UNKNOWN] for a kind this build does not know. */
internal enum class SteamContentSdkChallengeKind {
    NONE,
    EMAIL,
    MOBILE,
    DEVICE_CONFIRMATION,
    QR,
    UNKNOWN,
}

/** The SDK session failure ordinals this app understands, with [UNKNOWN] for one it does not know. */
internal enum class SteamContentSdkSessionFailure {
    NONE,
    INVALID_INPUT,
    AUTHENTICATION_FAILED,
    NETWORK,
    UNSUPPORTED,
    SESSION_EXPIRED,
    CANCELLED,
    INTERNAL,
    PROTOCOL_ADAPTER,
    RATE_LIMITED,
    UNKNOWN,
}

/** What one host-scheduled maintenance step did, with [UNKNOWN] for a step this build does not know. */
internal enum class SteamContentSdkMaintenanceStep {
    IDLE,
    HEARTBEAT_SENT,
    TIMED_OUT,
    RECONNECTED,
    SESSION_ENDED,
    UNKNOWN,
}

/** What one host-scheduled drain found, with [UNKNOWN] for an outcome this build does not know. */
internal enum class SteamContentSdkPumpOutcome {
    IDLE,
    READ,
    UNKNOWN,
}

/** One maintenance step's result, with the SDK's ordinal already resolved. */
internal data class SteamContentSdkMaintenance(
    val step: SteamContentSdkMaintenanceStep,
    val replayableRequests: Long = 0L,
    val abandonedRequests: Long = 0L,
)

/** One drain's result, with the SDK's ordinal already resolved. */
internal data class SteamContentSdkPump(
    val outcome: SteamContentSdkPumpOutcome,
    val messages: Int = 0,
)

/** What a rebuild abandoned or why it failed. Rebuilding never re-sends an operation. */
internal data class SteamContentSdkReconnect(
    val replayableRequests: Long = 0L,
    val abandonedRequests: Long = 0L,
    val failure: SteamContentSdkSessionFailure = SteamContentSdkSessionFailure.NONE,
) {
    val succeeded: Boolean get() = failure == SteamContentSdkSessionFailure.NONE
}

/**
 * How a pending logon challenge may be confirmed, mirroring the SDK's own ordinals and bits.
 *
 * The ordinals are what [SteamContentSdkPlatformSession.chooseGuard] takes; the bits are what
 * [SteamContentSdkPlatformSession.guardChoices] reports. The backend reads this vocabulary rather than the
 * SDK's constants so that no SDK type crosses this seam, which is what the rest of this file is for.
 */
internal object SteamContentSdkGuardChoice {
    const val EMAIL_CODE: Int = 1
    const val DEVICE_CODE: Int = 2
    const val DEVICE_CONFIRMATION: Int = 3

    const val EMAIL_CODE_BIT: Long = 1L shl 0
    const val DEVICE_CODE_BIT: Long = 1L shl 1
    const val DEVICE_CONFIRMATION_BIT: Long = 1L shl 2
}

/**
 * The signed-in account's own Steam profile.
 *
 * The SDK reports an avatar as the hash the service sent rather than a URL, so the URL is built at this seam
 * and nothing above it has to know how one is spelled.
 */
internal data class SteamContentSdkAccountProfile(
    val personaName: String?,
    val avatarUrl: String?,
)

/**
 * One session event with its SDK ordinal already resolved.
 *
 * The transport decision a heartbeat carries is deliberately not kept: this app only drains heartbeats,
 * so carrying that ordinal further would be an untranslated SDK value with no reader.
 */
internal sealed interface SteamContentSdkSessionEvent {
    data class StateChanged(
        val state: SteamContentSdkSessionState,
    ) : SteamContentSdkSessionEvent

    data class AuthenticationChallenge(
        val kind: SteamContentSdkChallengeKind,
    ) : SteamContentSdkSessionEvent

    data object PendingFailed : SteamContentSdkSessionEvent

    data class LoggedOut(
        val revoked: Boolean,
    ) : SteamContentSdkSessionEvent

    data class CommandFailed(
        val failure: SteamContentSdkSessionFailure,
    ) : SteamContentSdkSessionEvent

    data object Heartbeat : SteamContentSdkSessionEvent

    data object Unknown : SteamContentSdkSessionEvent
}

/** Maps the SDK's state ordinal onto the app's named state. Total; an unknown ordinal is [SteamContentSdkSessionState.UNKNOWN]. */
private fun steamContentSdkSessionState(ordinal: Int): SteamContentSdkSessionState =
    when (ordinal) {
        SessionState.DISCONNECTED -> SteamContentSdkSessionState.DISCONNECTED
        SessionState.CONNECTING -> SteamContentSdkSessionState.CONNECTING
        SessionState.CONNECTED -> SteamContentSdkSessionState.CONNECTED
        SessionState.AUTHENTICATING -> SteamContentSdkSessionState.AUTHENTICATING
        SessionState.AUTHENTICATED -> SteamContentSdkSessionState.AUTHENTICATED
        SessionState.RECONNECTING -> SteamContentSdkSessionState.RECONNECTING
        SessionState.CLOSED -> SteamContentSdkSessionState.CLOSED
        else -> SteamContentSdkSessionState.UNKNOWN
    }

/** Maps the SDK's challenge ordinal onto the app's named kind. Total. */
private fun steamContentSdkChallengeKind(ordinal: Int): SteamContentSdkChallengeKind =
    when (ordinal) {
        ChallengeKind.NONE -> SteamContentSdkChallengeKind.NONE
        ChallengeKind.EMAIL -> SteamContentSdkChallengeKind.EMAIL
        ChallengeKind.MOBILE -> SteamContentSdkChallengeKind.MOBILE
        ChallengeKind.DEVICE_CONFIRMATION -> SteamContentSdkChallengeKind.DEVICE_CONFIRMATION
        ChallengeKind.QR -> SteamContentSdkChallengeKind.QR
        else -> SteamContentSdkChallengeKind.UNKNOWN
    }

/** Maps the SDK's failure ordinal onto the app's named failure. Total. */
private fun steamContentSdkSessionFailure(ordinal: Long): SteamContentSdkSessionFailure =
    when (ordinal) {
        SessionFailure.NONE -> SteamContentSdkSessionFailure.NONE
        SessionFailure.INVALID_INPUT -> SteamContentSdkSessionFailure.INVALID_INPUT
        SessionFailure.AUTHENTICATION_FAILED -> SteamContentSdkSessionFailure.AUTHENTICATION_FAILED
        SessionFailure.NETWORK -> SteamContentSdkSessionFailure.NETWORK
        SessionFailure.UNSUPPORTED -> SteamContentSdkSessionFailure.UNSUPPORTED
        SessionFailure.SESSION_EXPIRED -> SteamContentSdkSessionFailure.SESSION_EXPIRED
        SessionFailure.CANCELLED -> SteamContentSdkSessionFailure.CANCELLED
        SessionFailure.INTERNAL -> SteamContentSdkSessionFailure.INTERNAL
        SessionFailure.PROTOCOL_ADAPTER -> SteamContentSdkSessionFailure.PROTOCOL_ADAPTER
        SessionFailure.RATE_LIMITED -> SteamContentSdkSessionFailure.RATE_LIMITED
        else -> SteamContentSdkSessionFailure.UNKNOWN
    }

/** Maps the SDK's maintenance-step ordinal onto the app's named step. Total. */
private fun steamContentSdkMaintenanceStep(ordinal: Int): SteamContentSdkMaintenanceStep =
    when (ordinal) {
        SessionMaintenanceStep.IDLE -> SteamContentSdkMaintenanceStep.IDLE
        SessionMaintenanceStep.HEARTBEAT_SENT -> SteamContentSdkMaintenanceStep.HEARTBEAT_SENT
        SessionMaintenanceStep.TIMED_OUT -> SteamContentSdkMaintenanceStep.TIMED_OUT
        SessionMaintenanceStep.RECONNECTED -> SteamContentSdkMaintenanceStep.RECONNECTED
        SessionMaintenanceStep.SESSION_ENDED -> SteamContentSdkMaintenanceStep.SESSION_ENDED
        else -> SteamContentSdkMaintenanceStep.UNKNOWN
    }

/** Maps the SDK's drain outcome onto the app's named outcome. Total. */
private fun steamContentSdkPumpOutcome(ordinal: Int): SteamContentSdkPumpOutcome =
    when (ordinal) {
        SessionPumpOutcome.IDLE -> SteamContentSdkPumpOutcome.IDLE
        SessionPumpOutcome.READ -> SteamContentSdkPumpOutcome.READ
        else -> SteamContentSdkPumpOutcome.UNKNOWN
    }

/**
 * Resolves one polled event's kind and payload into an app-owned event. Total.
 *
 * Every payload ordinal is read here, so the session backend and everything above it deal only in the
 * named values above; an event kind or payload this build does not know becomes [SteamContentSdkSessionEvent.Unknown].
 */
private fun steamContentSdkSessionEvent(
    kind: Int,
    value: Long,
): SteamContentSdkSessionEvent =
    when (kind) {
        SessionEventKind.STATE_CHANGED -> SteamContentSdkSessionEvent.StateChanged(steamContentSdkSessionState(value.toInt()))
        SessionEventKind.HEARTBEAT -> SteamContentSdkSessionEvent.Heartbeat
        SessionEventKind.AUTHENTICATION_CHALLENGE ->
            SteamContentSdkSessionEvent.AuthenticationChallenge(steamContentSdkChallengeKind(value.toInt()))
        SessionEventKind.PENDING_FAILED -> SteamContentSdkSessionEvent.PendingFailed
        SessionEventKind.LOGGED_OUT -> SteamContentSdkSessionEvent.LoggedOut(revoked = value != 0L)
        SessionEventKind.COMMAND_FAILED -> SteamContentSdkSessionEvent.CommandFailed(steamContentSdkSessionFailure(value))
        else -> SteamContentSdkSessionEvent.Unknown
    }

/** Maps an SDK lifecycle state onto the phase the app's login UI already renders. */
internal fun steamContentSdkSessionPhase(state: SteamContentSdkSessionState): SteamSessionPhase =
    when (state) {
        SteamContentSdkSessionState.DISCONNECTED -> SteamSessionPhase.SIGNED_OUT
        SteamContentSdkSessionState.AUTHENTICATED -> SteamSessionPhase.SIGNED_IN
        SteamContentSdkSessionState.CONNECTING,
        SteamContentSdkSessionState.CONNECTED,
        SteamContentSdkSessionState.AUTHENTICATING,
        SteamContentSdkSessionState.RECONNECTING,
        -> SteamSessionPhase.SIGNING_IN
        SteamContentSdkSessionState.CLOSED,
        SteamContentSdkSessionState.UNKNOWN,
        -> SteamSessionPhase.FAILED
    }

/**
 * Maps an SDK challenge kind onto the phase the app's login UI renders for it.
 *
 * A code challenge and a device challenge are different phases on purpose: the UI shows a code field for
 * the first and a "confirm on your phone" instruction for the second. A kind this build does not know is
 * a failure rather than a silent guess at one of them.
 */
internal fun steamContentSdkChallengePhase(kind: SteamContentSdkChallengeKind): SteamSessionPhase =
    when (kind) {
        SteamContentSdkChallengeKind.EMAIL,
        SteamContentSdkChallengeKind.MOBILE,
        -> SteamSessionPhase.WAITING_FOR_CODE
        SteamContentSdkChallengeKind.DEVICE_CONFIRMATION,
        SteamContentSdkChallengeKind.QR,
        -> SteamSessionPhase.WAITING_FOR_DEVICE_CONFIRMATION
        SteamContentSdkChallengeKind.NONE -> SteamSessionPhase.SIGNING_IN
        SteamContentSdkChallengeKind.UNKNOWN -> SteamSessionPhase.FAILED
    }

/**
 * Whether the SDK's own detail says the *service* judged this credential.
 *
 * The failure class alone must never authorise deleting the stored account, and the device showed why: the
 * SDK reports a CM route failure as an authentication failure too, so a route hiccup arrived as
 * `authentication failed during AccessTokenLogon cause=CmRoute (result=None)` and the stored sign-in was
 * thrown away for it. Only a detail naming the remote result is evidence that the service answered - a
 * refusal - and anything unrecognised, including no detail at all, keeps the credential. Keeping a dead token
 * costs one refused restore; deleting a live one costs the user a full sign-in with a Guard code.
 */
internal fun serviceRefusedCredential(detail: String?): Boolean {
    if (detail == null || !detail.contains(REMOTE_RESULT_CAUSE_MARKER)) return false
    val result = REMOTE_RESULT_PATTERN.find(detail)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: return false
    return result in CREDENTIAL_REFUSAL_RESULTS
}

internal fun isRemoteRateLimit(detail: String?): Boolean =
    detail != null && detail.contains(REMOTE_RESULT_CAUSE_MARKER) &&
        REMOTE_RESULT_PATTERN.find(detail)?.groupValues?.getOrNull(1)?.toIntOrNull() == 84

/** Remote results that actually invalidate a stored credential, rather than asking the client to retry later. */
private val CREDENTIAL_REFUSAL_RESULTS = setOf(5, 15, 26, 27)
private val REMOTE_RESULT_PATTERN = Regex("result=Some\\((\\d+)\\)")
private const val REMOTE_RESULT_CAUSE_MARKER = "cause=RemoteResult"

/**
 * Whether the session domain is in the middle of an attempt.
 *
 * A download must not open its own session while an attempt is in flight: that asks for a second live session
 * for the same account, which the peer refuses, and the device reading shows the cost - a paused task resuming
 * into a session rebuild was answered `protocol adapter failed` and the download failed.
 */
internal fun SteamSessionPhase.isAttemptInFlight(): Boolean =
    this == SteamSessionPhase.SIGNING_IN ||
        this == SteamSessionPhase.WAITING_FOR_DEVICE_CONFIRMATION ||
        this == SteamSessionPhase.WAITING_FOR_CODE

/** Maps an SDK session failure onto the phase the app publishes for it. */
internal fun steamContentSdkFailurePhase(failure: SteamContentSdkSessionFailure): SteamSessionPhase =
    when (failure) {
        SteamContentSdkSessionFailure.NONE -> SteamSessionPhase.SIGNING_IN
        SteamContentSdkSessionFailure.SESSION_EXPIRED -> SteamSessionPhase.EXPIRED
        SteamContentSdkSessionFailure.CANCELLED -> SteamSessionPhase.SIGNED_OUT
        SteamContentSdkSessionFailure.INVALID_INPUT,
        SteamContentSdkSessionFailure.AUTHENTICATION_FAILED,
        SteamContentSdkSessionFailure.NETWORK,
        SteamContentSdkSessionFailure.UNSUPPORTED,
        SteamContentSdkSessionFailure.INTERNAL,
        SteamContentSdkSessionFailure.PROTOCOL_ADAPTER,
        SteamContentSdkSessionFailure.RATE_LIMITED,
        SteamContentSdkSessionFailure.UNKNOWN,
        -> SteamSessionPhase.FAILED
    }

/**
 * The SDK session handle as this app uses it: named state, resolved events, and the logon calls.
 *
 * It exists so the session backend's flow is exercised by a JVM unit test without a device or the native
 * library. Methods take and return only app-owned types or opaque bytes; no SDK ordinal or SDK type crosses it.
 */
internal interface SteamContentSdkPlatformSession : Closeable {
    /** Current authenticated authorization generation; distinct from the native handle's close fence. */
    fun authorizationGeneration(): Long? = null

    fun supportsAccountLogon(): Boolean

    fun supportsRestore(): Boolean

    fun state(): SteamContentSdkSessionState

    fun pollEvent(timeoutMs: Int): SteamContentSdkSessionEvent?

    /** Publishes this authenticated generation only after the Backend accepts its attempt result. */
    fun publishAuthenticated(): Boolean = true

    /**
     * Performs one host-scheduled maintenance step.
     *
     * The SDK runs no background loop of its own, so scheduling belongs here: this is what sends a due
     * heartbeat and what recovers a connection the peer has stopped answering. [autoReconnect] opts in to
     * rebuilding the session from the token the SDK retained.
     */
    fun maintain(autoReconnect: Boolean): SteamContentSdkMaintenance

    /** Drains whatever the peer already sent. An idle link reports [SteamContentSdkPumpOutcome.IDLE]. */
    fun pump(): SteamContentSdkPump

    /** Re-establishes the session from the retained token. Nothing is re-sent automatically. */
    fun reconnect(): SteamContentSdkReconnect

    /**
     * The signed-in account's own profile, or null when no account is signed in or the engine cannot answer.
     *
     * This is what the profile screen shows as the account's name and avatar; without it the screen has only
     * the account name it was given at logon, and no picture at all.
     */
    fun accountProfile(): SteamContentSdkAccountProfile?

    /**
     * Every confirmation the pending logon challenge allows, as a mask of the SDK's guard-choice bits; 0 means
     * no challenge is pending.
     *
     * This is the service's answer for the account, so it is what decides whether a device approval can be
     * replaced with a code the account holder types.
     */
    fun guardChoices(): Long

    /** Selects one of [guardChoices] for the pending challenge; the SDK publishes the challenge again. */
    fun chooseGuard(choice: Int)

    /** The pending challenge identifier, or null when the SDK reports none. An opaque value, never logged. */
    fun challengeId(): ByteArray?
    /**
     * The refresh token the SDK retained after a logon, or null when it retained none.
     *
     * A secret: the caller stores it once and zeroes its copy; nothing here logs it.
     */
    fun refreshToken(): ByteArray?

    /**
     * The SDK's own description of its last failure, or null when it reports none.
     *
     * The SDK bounds the text, strips control characters, and redacts it before storing it, so this is a
     * diagnostic and not credential material: it names the step that failed and, for a remote result, the
     * result code. Reading it is what turns the class this app assigns a failure into a cause.
     */
    fun lastError(): String?

    fun beginAccountLogon(
        accountName: String,
        password: ByteArray,
    )

    fun restore(
        accountName: String,
        refreshToken: ByteArray,
    )

    fun respondToChallenge(
        challengeId: ByteArray,
        answer: ByteArray,
    )

    fun logout()
}

/**
 * Opens the one SDK session the session backend owns.
 *
 * Returns null when the SDK cannot be used on this device; throws when the platform route is unavailable.
 * Either way the caller fails rather than falling back to another backend.
 */
internal interface SteamContentSdkPreparedRoute

internal interface SteamContentSdkPlatform {
    /** Probes the live Steam Directory route without opening an SDK session. */
    suspend fun prepareLiveRoute(): SteamContentSdkPreparedRoute?

    /** Opens the SDK only from the opaque route produced by [prepareLiveRoute]. */
    suspend fun openPrepared(route: SteamContentSdkPreparedRoute): SteamContentSdkPlatformSession?

    suspend fun open(): SteamContentSdkPlatformSession?

    /** Opens one bounded live-candidate retry after the SDK classified a CM failure as network-related. */
    suspend fun openWithLiveCandidates(): SteamContentSdkPlatformSession?
}

/**
 * The platform hook's session as [SteamContentSdkPlatformSession].
 *
 * This is the only class that translates SDK ordinals. It supplies the host route from the same factory the
 * download path uses, begins logon and restore through the hook, and hands polling and the challenge id back
 * as named values. It never retains a password or a Guard answer: each is passed to the hook for one call.
 */
internal class SteamContentSdkEnginePlatform(
    private val engine: SteamContentSdkEngine,
    private val routes: SteamContentSdkRouteFactory,
    private val authenticatedSessions: SteamContentSdkAuthenticatedSessionRegistry,
) : SteamContentSdkPlatform {
    private class PreparedRoute(
        val owner: SteamContentSdkEnginePlatform,
        val route: SteamContentSdkEngine.Route,
    ) : SteamContentSdkPreparedRoute

    override suspend fun prepareLiveRoute(): SteamContentSdkPreparedRoute? =
        routes.platformRoute(refreshLive = true)?.let { route -> PreparedRoute(this, route) }

    override suspend fun openPrepared(route: SteamContentSdkPreparedRoute): SteamContentSdkPlatformSession? {
        val prepared = route as? PreparedRoute
            ?: error("The prepared Steam route belongs to another platform")
        check(prepared.owner === this) { "The prepared Steam route belongs to another platform" }
        return openRoute(prepared.route)
    }

    override suspend fun open(): SteamContentSdkPlatformSession? = openPlatformRoute(refreshLive = false)

    override suspend fun openWithLiveCandidates(): SteamContentSdkPlatformSession? =
        openPlatformRoute(refreshLive = true)

    private suspend fun openPlatformRoute(refreshLive: Boolean): SteamContentSdkPlatformSession? {
        val route = routes.platformRoute(refreshLive = refreshLive)
        if (route == null) {
            Log.w(SDK_DIAGNOSTIC_TAG, "[CM-DIAG] stage=route_unavailable refreshLive=$refreshLive")
            return null
        }
        return openRoute(route)
    }

    private fun openRoute(route: SteamContentSdkEngine.Route): SteamContentSdkPlatformSession? {
        val traceId = SDK_DIAGNOSTIC_SEQUENCE.incrementAndGet()
        val started = System.nanoTime()
        val exit = when {
            route.cmProxy == null -> "system"
            route.cmProxyAuthorization != null -> "app_bridge"
            else -> "configured_proxy"
        }
        val candidates = route.cmCandidates.orEmpty().lineSequence()
            .map(String::trim)
            .filter { it.matches(Regex("[a-zA-Z0-9.-]+\\.steamserver\\.net:[0-9]{2,5}")) }
            .take(MAX_CM_CANDIDATES)
            .joinToString(",")
        Log.i(SDK_DIAGNOSTIC_TAG, "[CM-DIAG] id=$traceId stage=open_start transport=${route.transport} exit=$exit candidates=$candidates")
        return try {
            val handle = engine.openHandle(route)
            val elapsed = (System.nanoTime() - started) / 1_000_000L
            Log.i(SDK_DIAGNOSTIC_TAG, "[CM-DIAG] id=$traceId stage=open_end elapsedMs=$elapsed available=${handle != null}")
            handle?.let { SteamContentSdkEnginePlatformSession(engine, it, authenticatedSessions, traceId) }
        } catch (error: Exception) {
            Log.i(SDK_DIAGNOSTIC_TAG, "[CM-DIAG] id=$traceId stage=open_exception type=${error.javaClass.simpleName}")
            throw error
        }
    }
}

private const val SDK_DIAGNOSTIC_TAG = "WallHubSdkRoute"
private val SDK_DIAGNOSTIC_SEQUENCE = AtomicLong()

private class SteamContentSdkEnginePlatformSession(
    private val engine: SteamContentSdkEngine,
    private val sessionOwner: GenerationHandleOwner.Handle<SteamSession>,
    private val authenticatedSessions: SteamContentSdkAuthenticatedSessionRegistry,
    private val traceId: Long,
) : SteamContentSdkPlatformSession {
    private val traceStarted = System.nanoTime()

    private fun trace(stage: String) {
        val elapsed = (System.nanoTime() - traceStarted) / 1_000_000L
        Log.i(SDK_DIAGNOSTIC_TAG, "[CM-DIAG] id=$traceId stage=$stage elapsedMs=$elapsed")
    }
    override fun authorizationGeneration(): Long? = engine.sessionAuthorizationGeneration(session)

    private val session: SteamSession
        get() = sessionOwner.value
    /**
     * The account this session was started for, so the authenticated session can be published as one the
     * content path may borrow. Set by the logon and restore that started it, and never logged.
     */
    private var accountName: String? = null
    private var publishedGeneration: Long? = null

    override fun supportsAccountLogon(): Boolean =
        session.capabilities().supports(SessionCapabilityBits.ACCOUNT_LOGIN)

    override fun supportsRestore(): Boolean =
        session.capabilities().supports(SessionCapabilityBits.RESTORE)

    override fun state(): SteamContentSdkSessionState = steamContentSdkSessionState(session.state())

    override fun guardChoices(): Long = runCatching { session.guardChoices() }.getOrDefault(0L)

    override fun chooseGuard(choice: Int) {
        session.chooseGuard(choice)
    }

    override fun accountProfile(): SteamContentSdkAccountProfile? {
        val accountId = runCatching { session.accountId() }.getOrNull() ?: return null
        if (accountId <= 0L) return null
        // The profile read goes through the same player family the Workshop reads use, so the persona and the
        // avatar are the service's own answer rather than anything this app derived from a credential.
        val profiles = runCatching { engine.openPlayerProfiles(longArrayOf(accountId)) }.getOrNull() ?: return null
        return profiles.use {
            if (it.count() < 1) return@use null
            SteamContentSdkAccountProfile(
                personaName =
                    it.text(0, PlayerProfileField.PERSONA_NAME)?.trim()?.takeIf(String::isNotBlank),
                avatarUrl = it.text(0, PlayerProfileField.AVATAR_HASH).toSteamAvatarUrl(),
            )
        }
    }

    override fun pollEvent(timeoutMs: Int): SteamContentSdkSessionEvent? =
        session.pollEvent(timeoutMs)?.let { event ->
            if (event.kind == SessionEventKind.STATE_CHANGED) {
                trace("state_${steamContentSdkSessionState(event.value.toInt()).name.lowercase()}")
            } else {
                trace("event_kind_${event.kind}")
            }
            steamContentSdkSessionEvent(event.kind, event.value)
        }

    override fun publishAuthenticated(): Boolean {
        val name = accountName ?: return false
        val generation = authorizationGeneration() ?: return false
        val published = authenticatedSessions.publish(name, engine, generation) ?: return false
        publishedGeneration = published
        return true
    }

    override fun maintain(autoReconnect: Boolean): SteamContentSdkMaintenance {
        val outcome = engine.maintainSession(session, autoReconnect)
        return SteamContentSdkMaintenance(
            step = steamContentSdkMaintenanceStep(outcome.step),
            replayableRequests = outcome.replayableRequests,
            abandonedRequests = outcome.abandonedRequests,
        )
    }

    override fun pump(): SteamContentSdkPump {
        val outcome = engine.pumpSession(session)
        return SteamContentSdkPump(
            outcome = steamContentSdkPumpOutcome(outcome.outcome),
            messages = outcome.messages,
        )
    }

    override fun reconnect(): SteamContentSdkReconnect {
        val outcome = engine.reconnectSession(session)
        return SteamContentSdkReconnect(
            replayableRequests = outcome.replayableRequests,
            abandonedRequests = outcome.abandonedRequests,
            failure = steamContentSdkSessionFailure(outcome.failureOrdinal),
        )
    }

    override fun challengeId(): ByteArray? =
        runCatching { session.challengeText(ChallengeField.ID) }.getOrNull()?.takeIf { it.isNotEmpty() }

    override fun refreshToken(): ByteArray? =
        runCatching { session.refreshToken() }.getOrNull()

    override fun lastError(): String? =
        runCatching { session.lastError() }.getOrNull()?.takeIf { it.isNotBlank() }

    override fun beginAccountLogon(
        accountName: String,
        password: ByteArray,
    ) {
        check(session.capabilities().supports(SessionCapabilityBits.ACCOUNT_LOGIN)) {
            "The Steam Content SDK session cannot begin an account logon"
        }
        trace("logon_command_start")
        try {
            session.beginAccountLogon(accountName.toByteArray(Charsets.UTF_8), password)
            trace("logon_command_return")
        } catch (error: Exception) {
            trace("logon_command_exception_${error.javaClass.simpleName}")
            throw error
        }
        this.accountName = accountName
    }

    override fun restore(
        accountName: String,
        refreshToken: ByteArray,
    ) {
        check(session.capabilities().supports(SessionCapabilityBits.RESTORE)) {
            "The Steam Content SDK session cannot restore a stored account"
        }
        session.restore(accountName.toByteArray(Charsets.UTF_8), refreshToken)
        this.accountName = accountName
    }

    override fun respondToChallenge(
        challengeId: ByteArray,
        answer: ByteArray,
    ) {
        session.respondToChallenge(challengeId, answer)
    }

    override fun logout() = engine.logoutSession(session)

    override fun close() {
        authenticatedSessions.clear(engine, publishedGeneration)
        // Only the session. This engine is the process-wide session engine, and a download or a range stream
        // may have borrowed it; closing the engine here is what turned a lost connection into
        // `invalid task handle` on a transfer that was still running.
        engine.releaseSession(sessionOwner)
    }
}
