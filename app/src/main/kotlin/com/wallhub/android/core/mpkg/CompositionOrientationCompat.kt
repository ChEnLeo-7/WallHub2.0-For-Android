package com.wallhub.android.core.mpkg

import android.content.Context

/** Per-install switch for the WE Android composition-layer orientation workaround. Off by default. */
object CompositionOrientationCompat {
    private const val PREFERENCES_NAME = "wallhub_mpkg_compat"
    private const val KEY_ENABLED = "composition_orientation_fix"

    fun isEnabled(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)

    fun setEnabled(
        context: Context,
        enabled: Boolean,
    ) {
        context.applicationContext
            .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
    }
}
