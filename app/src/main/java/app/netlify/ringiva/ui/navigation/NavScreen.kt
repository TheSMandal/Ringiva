package app.netlify.ringiva.ui.navigation

sealed class NavScreen(val route: String) {
    // 4 Main Bottom Tabs (Vivo Stock Phone order: Dial, Contacts, Favourites, Settings)
    object Dial : NavScreen("dial")
    object Contacts : NavScreen("contacts")
    object Favorites : NavScreen("favorites")
    object Settings : NavScreen("settings")

    // Backward-compatible references for Keypad & Recents (merged into Dial tab)
    object Keypad : NavScreen("dial")
    object Recents : NavScreen("dial")

    // Sub-screens
    object SipAccounts : NavScreen("sip_accounts")
    object AddEditAccount : NavScreen("add_edit_account")
    object DialPadCustomizer : NavScreen("dialpad_customizer")
    object CallerIdCustomizer : NavScreen("caller_id_customizer")
    object SipDiagnostics : NavScreen("sip_diagnostics")
    object NetworkDiagnostics : NavScreen("network_diagnostics")
    object ReliableIncomingCenter : NavScreen("reliable_incoming_center")
    object PermissionsCenter : NavScreen("permissions_center")
    object BatteryBackgroundCenter : NavScreen("battery_background_center")
    object CallRecordings : NavScreen("call_recordings")
    object BlockedNumbers : NavScreen("blocked_numbers")
    object DndSettings : NavScreen("dnd_settings")
    object NotificationSettings : NavScreen("notification_settings")
    object AudioQualitySettings : NavScreen("audio_quality_settings")
    object RingtoneSettings : NavScreen("ringtone_settings")
    object CodecsSettings : NavScreen("codecs_settings")
    object CountryDialingSettings : NavScreen("country_dialing_settings")
    object About : NavScreen("about")
}
