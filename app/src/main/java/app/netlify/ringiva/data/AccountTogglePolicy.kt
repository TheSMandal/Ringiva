package app.netlify.ringiva.data

/**
 * Pure decisions behind the per-account ON/OFF switch (v1.1.27,
 * Samim's order: switch an added SIP account off/on from the list
 * without deleting it and without opening the edit screen).
 *
 * The mechanism already existed — SipAccountEntity.isEnabled plus
 * the edit screen's "Stay registered" switch. This policy is the
 * one place that decides what a toggle means, so the list switch,
 * the edit-screen save and the unit tests all agree:
 *
 *  - OFF: isEnabled = false and status = "Disabled" persisted
 *    together (never a stale "Registered" badge), then the engine
 *    unregisters the account at once.
 *  - ON: isEnabled = true and status = "Registering" persisted
 *    together, then the engine registers it at once; the real
 *    outcome replaces "Registering" via onRegState.
 *  - Disabling the default promotes the next enabled account to
 *    default (mirroring delete promotion), so the default is a
 *    working account whenever one exists. When no enabled account
 *    remains, the disabled account keeps the default flag — there
 *    is nothing honest to promote, and dialling then toasts that
 *    every account is off instead of failing inside the engine.
 *  - A toggle for the account a live/ringing call is using is
 *    refused: deleting the account delegate mid-call is the
 *    disconnect/native-crash class. Sessions carry the account
 *    name (ActiveCallSession.accountName is the only account
 *    identity a session has), so the guard matches on name; two
 *    accounts sharing one name are both refused during a call on
 *    either — refusing is the safe side.
 *
 * Pure Kotlin: unit-tested without Android or the engine.
 */
object AccountTogglePolicy {

    const val STATUS_DISABLED = "Disabled"
    const val STATUS_REGISTERING = "Registering"

    /** The account facts the policy needs, in DAO list order
     *  (isDefault DESC, id ASC — the order the user sees). */
    data class AccountState(
        val id: Long,
        val isDefault: Boolean,
        val isEnabled: Boolean
    )

    /** Status persisted together with the enabled flag, so the
     *  badge can never show a stale registration state. */
    fun statusFor(enabled: Boolean): String =
        if (enabled) STATUS_REGISTERING else STATUS_DISABLED

    /**
     * When [disablingId] is the default being switched off, the id
     * of the next enabled account to promote to default, or null
     * when the disabled account is not the default or no enabled
     * account remains (keep the flag where it is).
     */
    fun promotionIdOnDisable(
        accounts: List<AccountState>,
        disablingId: Long
    ): Long? {
        val disabling = accounts.firstOrNull { it.id == disablingId }
            ?: return null
        if (!disabling.isDefault) return null
        return accounts.firstOrNull { it.id != disablingId && it.isEnabled }?.id
    }

    /**
     * True when a live or ringing call is using the account named
     * [accountName], so its toggle must wait until the call ends.
     */
    fun isBlockedByCall(
        accountName: String,
        activeCallAccountName: String?,
        incomingCallAccountName: String?
    ): Boolean {
        if (accountName.isBlank()) {
            // A nameless account cannot be matched to a session;
            // if any call is live, refuse rather than guess.
            return activeCallAccountName != null ||
                incomingCallAccountName != null
        }
        return accountName == activeCallAccountName ||
            accountName == incomingCallAccountName
    }
}
