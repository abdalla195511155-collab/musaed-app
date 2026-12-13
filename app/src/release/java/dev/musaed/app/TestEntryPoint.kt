package dev.musaed.app

import android.content.Intent

/** Release builds have no test entry point: the extra is ignored and nothing reads it. */
object TestEntryPoint {
    fun startRoute(intent: Intent?): String? = null
}
