package app.netlify.ringiva

import app.netlify.ringiva.data.NotificationConfig
import app.netlify.ringiva.data.NotificationKind
import org.junit.Assert.*
import org.junit.Test

/**
 * FIX (1.1.19): Settings → Notifications — one ON/OFF switch per
 * notification type. All default ON (today's behaviour); each switch
 * really gates its own notification and nothing else. Pure-logic tests:
 * CI runs only assembleRelease, so these are a local safety net, not a
 * CI gate — stated plainly.
 */
class NotificationConfigTest {

    @Test
    fun testDefaultsAreAllOn() {
        val cfg = NotificationConfig()
        assertTrue(cfg.incomingCall)
        assertTrue(cfg.activeCall)
        assertTrue(cfg.silencedCall)
        assertTrue(cfg.backgroundService)
        assertTrue(cfg.anyCallNotificationOn)
        assertTrue(cfg.shouldPost(NotificationKind.INCOMING_CALL))
        assertTrue(cfg.shouldPost(NotificationKind.ACTIVE_CALL))
        assertTrue(cfg.shouldPost(NotificationKind.SILENCED_CALL))
        assertTrue(cfg.shouldPost(NotificationKind.BACKGROUND_SERVICE))
    }

    @Test
    fun testEachSwitchGatesOnlyItsOwnKind() {
        val incomingOff = NotificationConfig(incomingCall = false)
        assertFalse(incomingOff.shouldPost(NotificationKind.INCOMING_CALL))
        assertTrue(incomingOff.shouldPost(NotificationKind.ACTIVE_CALL))
        assertTrue(incomingOff.shouldPost(NotificationKind.SILENCED_CALL))
        assertTrue(incomingOff.shouldPost(NotificationKind.BACKGROUND_SERVICE))
        assertTrue(incomingOff.anyCallNotificationOn)

        val activeOff = NotificationConfig(activeCall = false)
        assertTrue(activeOff.shouldPost(NotificationKind.INCOMING_CALL))
        assertFalse(activeOff.shouldPost(NotificationKind.ACTIVE_CALL))
        assertTrue(activeOff.shouldPost(NotificationKind.SILENCED_CALL))
        assertTrue(activeOff.shouldPost(NotificationKind.BACKGROUND_SERVICE))

        val silencedOff = NotificationConfig(silencedCall = false)
        assertTrue(silencedOff.shouldPost(NotificationKind.INCOMING_CALL))
        assertTrue(silencedOff.shouldPost(NotificationKind.ACTIVE_CALL))
        assertFalse(silencedOff.shouldPost(NotificationKind.SILENCED_CALL))

        val serviceOff = NotificationConfig(backgroundService = false)
        assertTrue(serviceOff.shouldPost(NotificationKind.INCOMING_CALL))
        assertTrue(serviceOff.shouldPost(NotificationKind.ACTIVE_CALL))
        assertTrue(serviceOff.shouldPost(NotificationKind.SILENCED_CALL))
        assertFalse(serviceOff.shouldPost(NotificationKind.BACKGROUND_SERVICE))
        // The keep-alive switch does not affect the call notifications.
        assertTrue(serviceOff.anyCallNotificationOn)
    }

    @Test
    fun testAllCallNotificationsOff() {
        val cfg = NotificationConfig(
            incomingCall = false,
            activeCall = false,
            silencedCall = false
        )
        assertFalse(cfg.anyCallNotificationOn)
        assertFalse(cfg.shouldPost(NotificationKind.INCOMING_CALL))
        assertFalse(cfg.shouldPost(NotificationKind.ACTIVE_CALL))
        assertFalse(cfg.shouldPost(NotificationKind.SILENCED_CALL))
        // The background service switch is independent.
        assertTrue(cfg.shouldPost(NotificationKind.BACKGROUND_SERVICE))
    }
}
