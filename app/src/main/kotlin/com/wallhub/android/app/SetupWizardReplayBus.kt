package com.wallhub.android.app

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Session-scoped request to replay the setup wizard from settings.
 *
 * Replaying must never rewrite the persisted completion flag: if the app is killed before the
 * wizard is finished, the next launch should go straight to the main shell instead of trapping
 * the user in the onboarding again. The persisted flag is only touched when the wizard actually
 * completes.
 */
internal object SetupWizardReplayBus {
    private val mutableActive = MutableStateFlow(false)
    val active: StateFlow<Boolean> = mutableActive.asStateFlow()

    fun start() {
        mutableActive.value = true
    }

    fun consume() {
        mutableActive.value = false
    }

    internal fun clearForTest() {
        mutableActive.value = false
    }
}