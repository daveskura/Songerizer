package com.songerizer.server

/**
 * Process-wide, in-memory snapshot of [AppServerService]'s status, so the Compose Admin screen
 * can show it without binding to the service -- mirrors how the old AdminServerHolder exposed
 * `isRunning` as a plain property.
 */
object AppServerState {
    @Volatile
    var isAlive: Boolean = false

    @Volatile
    var addresses: List<String> = emptyList()

    @Volatile
    var lastError: String? = null

    /** true = bind loopback only (reach it via `adb forward`); false = bind all interfaces. */
    @Volatile
    var usbOnly: Boolean = false
}
