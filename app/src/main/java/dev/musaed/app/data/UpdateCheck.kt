package dev.musaed.app.data

/** Where an installed add-on stands against its repository's head commit. */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val commit: String) : UpdateState
    data class Failed(val message: String) : UpdateState
}

/**
 * An add-on is pinned to the commit it was installed from, so an update is a decision the user
 * makes: this only says whether the repo has moved past the pinned commit.
 */
object UpdateCheck {

    fun compare(pinned: String, head: String?): UpdateState {
        if (head.isNullOrBlank()) return UpdateState.Failed("مش قادر أقرا آخر commit من GitHub.")
        val pin = pinned.trim()
        if (pin.isEmpty()) return UpdateState.Available(head)
        val same = head.startsWith(pin) || pin.startsWith(head)
        return if (same) UpdateState.UpToDate else UpdateState.Available(head)
    }

    fun short(commit: String): String = commit.take(7)
}
