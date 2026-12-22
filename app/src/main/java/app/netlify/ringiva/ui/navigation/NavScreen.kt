package app.netlify.ringiva.ui.navigation

sealed class NavScreen(val route: String) {
    // 4 Main Bottom Tabs (Vivo Stock Phone order: Dial, Contacts, Favourites, Settings)
    object Dial : NavScreen("dial")
    object Contacts : NavScreen("contacts")
    object Favorites : NavScreen("favorites")
    object Settings : NavScreen("settings")

    // Sub-screens
    object SipAccounts : NavScreen("sip_accounts")
    object AddEditAccount : NavScreen("add_edit_account")
    object DialPadCustomizer : NavScreen("dialpad_customizer")
    object CallerIdCustomizer : NavScreen("caller_id_customizer")
    object SipDiagnostics : NavScreen("sip_diagnostics")
    object NetworkDiagnostics : NavScreen("network_diagnostics")
    object ReliableIncomingCenter : NavScreen("reliable_incoming_center")
    object CallRecordings : NavScreen("call_recordings")
    object BlockedNumbers : NavScreen("blocked_numbers")
    object DndSettings : NavScreen("dnd_settings")
    object NotificationSettings : NavScreen("notification_settings")
    object AudioQualitySettings : NavScreen("audio_quality_settings")
    object RingtoneSettings : NavScreen("ringtone_settings")
    object CodecsSettings : NavScreen("codecs_settings")
    object CountryDialingSettings : NavScreen("country_dialing_settings")
    object About : NavScreen("about")

    companion object {
        /**
         * Every screen that can sit on the back stack, by route.
         */
        // Lazy: eager init NPEs — companion init runs during
        // NavScreen class init before every nested object field is
        // assigned (proven by NavScreenRestoreTest on CI).
        private val BY_ROUTE: Map<String, NavScreen> by lazy { listOf(
            Dial, Contacts, Favorites, Settings,
            SipAccounts, AddEditAccount, DialPadCustomizer,
            CallerIdCustomizer, SipDiagnostics, NetworkDiagnostics,
            ReliableIncomingCenter, CallRecordings, BlockedNumbers,
            DndSettings, NotificationSettings, AudioQualitySettings,
            RingtoneSettings, CodecsSettings, CountryDialingSettings,
            About
        ).associateBy { it.route } }

        fun fromRoute(route: String): NavScreen? = BY_ROUTE[route]

        /**
         * Back-stack persistence (audit m-19): the stack is stored
         * as its routes joined by "," in a rememberSaveable String
         * (the same CSV pattern ContactsScreen uses for its
         * selection), so process death restores the exact stack
         * instead of dropping the user back on Dial.
         */
        fun encodeBackStack(stack: List<NavScreen>): String =
            stack.joinToString(",") { it.route }

        /**
         * Inverse of [encodeBackStack]. Unknown routes (a screen
         * removed in a newer build, corrupt saved state) are
         * dropped, never crashed on; the result always honours the
         * app's stack invariant — non-empty, Dial at the root, so
         * Back from the top lands on Dial and Back at Dial exits.
         */
        fun decodeBackStack(encoded: String): List<NavScreen> {
            val screens = encoded.split(",")
                .mapNotNull { fromRoute(it.trim()) }
            return when {
                screens.isEmpty() -> listOf(Dial)
                screens.first() == Dial -> screens
                else -> listOf(Dial) + screens
            }
        }
    }
}
