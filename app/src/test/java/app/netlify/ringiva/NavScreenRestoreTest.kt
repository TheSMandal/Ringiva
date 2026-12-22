package app.netlify.ringiva

import app.netlify.ringiva.ui.navigation.NavScreen
import org.junit.Assert.*
import org.junit.Test

/**
 * v1.1.26 audit m-19: navigation back-stack process-death restore.
 * MainActivity holds the stack as a route CSV in rememberSaveable;
 * these tests lock the encode/decode policy it relies on.
 */
class NavScreenRestoreTest {

    @Test
    fun roundTripPreservesStack() {
        val stacks = listOf(
            listOf(NavScreen.Dial),
            listOf(NavScreen.Dial, NavScreen.Contacts),
            listOf(NavScreen.Dial, NavScreen.Favorites),
            listOf(
                NavScreen.Dial, NavScreen.Settings,
                NavScreen.SipAccounts, NavScreen.AddEditAccount
            ),
            listOf(
                NavScreen.Dial, NavScreen.Settings,
                NavScreen.ReliableIncomingCenter
            )
        )
        for (stack in stacks) {
            assertEquals(
                stack,
                NavScreen.decodeBackStack(NavScreen.encodeBackStack(stack))
            )
        }
    }

    @Test
    fun everyScreenRoundTrips() {
        val screens = listOf(
            NavScreen.Contacts, NavScreen.Favorites, NavScreen.Settings,
            NavScreen.SipAccounts, NavScreen.AddEditAccount,
            NavScreen.DialPadCustomizer, NavScreen.CallerIdCustomizer,
            NavScreen.SipDiagnostics, NavScreen.NetworkDiagnostics,
            NavScreen.ReliableIncomingCenter, NavScreen.CallRecordings,
            NavScreen.BlockedNumbers, NavScreen.DndSettings,
            NavScreen.NotificationSettings, NavScreen.AudioQualitySettings,
            NavScreen.RingtoneSettings, NavScreen.CodecsSettings,
            NavScreen.CountryDialingSettings, NavScreen.About
        )
        for (screen in screens) {
            val stack = listOf(NavScreen.Dial, screen)
            assertEquals(
                stack,
                NavScreen.decodeBackStack(NavScreen.encodeBackStack(stack))
            )
            assertEquals(screen, NavScreen.fromRoute(screen.route))
        }
    }

    @Test
    fun corruptOrEmptySavedStateFallsBackToDialRoot() {
        assertEquals(listOf(NavScreen.Dial), NavScreen.decodeBackStack(""))
        assertEquals(listOf(NavScreen.Dial), NavScreen.decodeBackStack("garbage"))
        assertEquals(listOf(NavScreen.Dial), NavScreen.decodeBackStack(",,"))
        assertNull(NavScreen.fromRoute("no_such_screen"))
    }

    @Test
    fun unknownRoutesAreDroppedNotCrashedOn() {
        // A screen removed in a newer build must not crash restore
        // or lose the rest of the stack.
        assertEquals(
            listOf(NavScreen.Dial, NavScreen.Settings),
            NavScreen.decodeBackStack("dial,removed_screen,settings")
        )
    }

    @Test
    fun dialRootInvariantAlwaysRestored() {
        // Back from the top must land on Dial, never exit from a
        // sub-screen: a stack without the root gets it prepended.
        assertEquals(
            listOf(NavScreen.Dial, NavScreen.Settings),
            NavScreen.decodeBackStack("settings")
        )
        assertEquals(
            listOf(
                NavScreen.Dial, NavScreen.SipAccounts,
                NavScreen.AddEditAccount
            ),
            NavScreen.decodeBackStack("sip_accounts,add_edit_account")
        )
    }
}
