package com.wallhub.android.feature.detail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/** Restoring a closed transport requires a new stream, never a resume call on a cancelled SDK handle. */
data class VideoPlaybackCheckpoint(val positionMs: Long, val playWhenReady: Boolean)

/** One route-level owner covers both inline and fullscreen views of the same online stream. */
@Composable
internal fun OnlinePlaybackLifecycleEffect(onStop: () -> Unit, onStart: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentStop = rememberUpdatedState(onStop)
    val currentStart = rememberUpdatedState(onStart)
    DisposableEffect(lifecycle) {
        val gate = OnlinePlaybackLifecycleGate({ currentStop.value() }, { currentStart.value() })
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> gate.onStop()
                Lifecycle.Event.ON_START -> gate.onStart()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
}

internal class OnlinePlaybackLifecycleGate(private val stop: () -> Unit, private val start: () -> Unit) {
    // A new observer may attach after a configuration change while its ViewModel is still backgrounded.
    // Deliver the initial ON_START as well; ViewModel ownership makes it an idempotent no-op otherwise.
    private var stopped: Boolean? = null

    fun onStop() {
        if (stopped == true) return
        stopped = true
        stop()
    }

    fun onStart() {
        if (stopped == false) return
        stopped = false
        start()
    }
}
