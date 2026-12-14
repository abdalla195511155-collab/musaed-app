package dev.musaed.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Release builds have no test entry point: the extra is ignored, nothing is ever seeded, and the
 * flow the chat watches is always empty.
 */
object TestEntryPoint {

    fun startRoute(intent: Intent?): String? = null

    private val empty = MutableStateFlow<List<String>>(emptyList())
    val seededAttachments: StateFlow<List<String>> = empty

    fun seedAttachments(paths: List<String>) = Unit

    fun takeSeeded(context: Context): List<Uri> = emptyList()
}
