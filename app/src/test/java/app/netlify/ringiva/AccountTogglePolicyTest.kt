package app.netlify.ringiva

import app.netlify.ringiva.data.AccountTogglePolicy
import app.netlify.ringiva.data.AccountTogglePolicy.AccountState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.1.27 per-account ON/OFF switch decisions: badge status moves
 * with the flag, disabling the default promotes the next enabled
 * account, all-disabled keeps the flag, and a live/ringing call
 * on the account blocks the toggle.
 */
class AccountTogglePolicyTest {

    @Test
    fun statusMovesWithTheFlag() {
        assertEquals("Disabled", AccountTogglePolicy.statusFor(false))
        assertEquals("Registering", AccountTogglePolicy.statusFor(true))
    }

    @Test
    fun disablingDefaultPromotesNextEnabled() {
        val accounts = listOf(
            AccountState(id = 1, isDefault = true, isEnabled = true),
            AccountState(id = 2, isDefault = false, isEnabled = false),
            AccountState(id = 3, isDefault = false, isEnabled = true)
        )
        // Skips the disabled account 2, promotes enabled 3.
        assertEquals(
            3L,
            AccountTogglePolicy.promotionIdOnDisable(accounts, 1)
        )
    }

    @Test
    fun disablingNonDefaultPromotesNobody() {
        val accounts = listOf(
            AccountState(id = 1, isDefault = true, isEnabled = true),
            AccountState(id = 2, isDefault = false, isEnabled = true)
        )
        assertNull(AccountTogglePolicy.promotionIdOnDisable(accounts, 2))
    }

    @Test
    fun disablingLastEnabledKeepsDefaultFlag() {
        // All-disabled is an honest state: nothing to promote, the
        // disabled account keeps the default flag and dialling
        // toasts that every account is off.
        val accounts = listOf(
            AccountState(id = 1, isDefault = true, isEnabled = true),
            AccountState(id = 2, isDefault = false, isEnabled = false)
        )
        assertNull(AccountTogglePolicy.promotionIdOnDisable(accounts, 1))

        val single = listOf(
            AccountState(id = 1, isDefault = true, isEnabled = true)
        )
        assertNull(AccountTogglePolicy.promotionIdOnDisable(single, 1))
        assertNull(AccountTogglePolicy.promotionIdOnDisable(single, 99))
    }

    @Test
    fun liveOrRingingCallOnTheAccountBlocksToggle() {
        assertTrue(
            AccountTogglePolicy.isBlockedByCall(
                accountName = "Alliance",
                activeCallAccountName = "Alliance",
                incomingCallAccountName = null
            )
        )
        assertTrue(
            AccountTogglePolicy.isBlockedByCall(
                accountName = "Alliance",
                activeCallAccountName = null,
                incomingCallAccountName = "Alliance"
            )
        )
        // A call on a different account does not block this toggle.
        assertFalse(
            AccountTogglePolicy.isBlockedByCall(
                accountName = "Alliance",
                activeCallAccountName = "Other Provider",
                incomingCallAccountName = null
            )
        )
        assertFalse(
            AccountTogglePolicy.isBlockedByCall(
                accountName = "Alliance",
                activeCallAccountName = null,
                incomingCallAccountName = null
            )
        )
        // A nameless account cannot be matched to a session:
        // refuse while any call is live, allow when none is.
        assertTrue(
            AccountTogglePolicy.isBlockedByCall(
                accountName = "",
                activeCallAccountName = "Alliance",
                incomingCallAccountName = null
            )
        )
        assertFalse(
            AccountTogglePolicy.isBlockedByCall(
                accountName = "",
                activeCallAccountName = null,
                incomingCallAccountName = null
            )
        )
    }
}
