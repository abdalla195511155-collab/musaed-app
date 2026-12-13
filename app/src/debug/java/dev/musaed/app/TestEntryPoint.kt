package dev.musaed.app

import android.content.Intent

/**
 * Debug-only: lets an instrumented test start the app on a screen instead of walking there.
 *
 * This file exists only in the debug source set. The release build compiles the stub in
 * src/release, which ignores the extra, so a released APK has no way to be started past
 * onboarding or straight into settings by another app on the device.
 */
object TestEntryPoint {

    const val EXTRA_START_ROUTE = "dev.musaed.app.START_ROUTE"

    fun startRoute(intent: Intent?): String? =
        intent?.getStringExtra(EXTRA_START_ROUTE)?.takeIf { it.isNotBlank() }
}
