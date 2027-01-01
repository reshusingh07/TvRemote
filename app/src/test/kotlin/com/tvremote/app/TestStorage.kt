package com.tvremote.app

import android.app.Application
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.robolectric.Shadows.shadowOf

/** Keeps the main thread going, which the view model and its storage need. */
internal fun waitFor(what: String, condition: () -> Boolean) {
    val end = System.nanoTime() + 10_000_000_000
    while (!condition()) {
        check(System.nanoTime() < end) { "Waited too long for $what" }
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(5)
    }
}

internal fun Application.inStore(change: suspend SavedTvStore.() -> Unit) {
    val job = CoroutineScope(Dispatchers.IO).launch { SavedTvStore(savedTvFile).change() }
    waitFor("the storage") { job.isCompleted }
}

/** For the end of a test: a change that is still being saved would block the storage for all later tests. */
internal fun Application.finishSaving() = inStore { use("") }
