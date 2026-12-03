package app.netlify.ringiva.data

/**
 * FIX (1.1.19): one ON/OFF switch per notification type the app posts,
 * in Settings → Notifications. ALL default to true — exactly today's
 * behaviour; nothing changes unless the user flips a switch.
 *
 * The four kinds are the complete set of notifications the app posts
 * (verified: the app has no `notify()` calls; everything is a
 * foreground-service notification):
 * - INCOMING_CALL: the high-priority incoming-call notification with the
 *   full-screen intent (VoipCallService).
 * - ACTIVE_CALL: the ongoing-call notification with duration + End Call
 *   (VoipCallService).
 * - SILENCED_CALL: the quiet DND-silenced incoming notification
 *   (VoipCallService, no full-screen intent).
 * - BACKGROUND_SERVICE: the keep-alive "Ringiva is ready for calls"
 *   notification (SipKeepAliveService).
 *
 * Pure Kotlin (no Android imports) so the toggle rule is unit-testable
 * on the JVM. `shouldPost` is the single decision point the services
 * consult before posting.
 */
enum class NotificationKind {
    INCOMING_CALL,
    ACTIVE_CALL,
    SILENCED_CALL,
    BACKGROUND_SERVICE
}

data class NotificationConfig(
    val incomingCall: Boolean = true,
    val activeCall: Boolean = true,
    val silencedCall: Boolean = true,
    val backgroundService: Boolean = true
) {
    fun shouldPost(kind: NotificationKind): Boolean = when (kind) {
        NotificationKind.INCOMING_CALL -> incomingCall
        NotificationKind.ACTIVE_CALL -> activeCall
        NotificationKind.SILENCED_CALL -> silencedCall
        NotificationKind.BACKGROUND_SERVICE -> backgroundService
    }

    /** True when at least one VoipCallService notification is enabled. */
    val anyCallNotificationOn: Boolean
        get() = incomingCall || activeCall || silencedCall
}
