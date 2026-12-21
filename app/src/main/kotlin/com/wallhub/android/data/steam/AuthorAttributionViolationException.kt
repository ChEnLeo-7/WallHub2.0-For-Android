package com.wallhub.android.data.steam

/**
 * The Steam Content SDK provider answered an author-scoped GetUserFiles read with items owned by
 * somebody else: a provider contract violation, not a login, network or timeout failure. Carries
 * the requested author so the caller can fall back for exactly that author and nobody else.
 */
internal class AuthorAttributionViolationException(
    val authorSteamId: Long,
) : IllegalStateException("provider_contract_violation: provider returned an item for a different author")

/**
 * Precise classification of the provider contract violation: the message prefix the SDK provider
 * emits for cross-author answers, narrowed to the different-author form. Anything else (login
 * errors, schema problems, cancellation) stays out of this predicate.
 */
internal fun isProviderAuthorMismatch(error: Throwable): Boolean {
    val message = error.message ?: return false
    return message.startsWith("provider_contract_violation") && message.contains("different author")
}