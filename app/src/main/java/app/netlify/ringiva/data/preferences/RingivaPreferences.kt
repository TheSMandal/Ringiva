package app.netlify.ringiva.data.preferences

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import app.netlify.ringiva.data.NotificationConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@Immutable
data class DialPadConfig(
    val preset: String = "Vivo Stock",
    val buttonSizeDp: Int = 58,
    val spacingDp: Int = 12,
    val cornerRadiusDp: Int = 8,
    val numberFontSizeSp: Int = 28,
    val letterFontSizeSp: Int = 7,
    val isBold: Boolean = true,
    val hapticFeedback: Boolean = true,
    val buttonSound: Boolean = true,
    val animatedPress: Boolean = true,
    val backgroundStyle: String = "Flat", // Filled, Glass, Outlined, Flat, Glyph
    val transparencyAlpha: Float = 1.0f,
    val density: String = "Compact" // Compact, Comfortable, Spacious
)

@Immutable
data class CallerIdConfig(
    val preset: String = "Ringiva Modern",
    val isFullScreen: Boolean = true,
    val nameFontSizeSp: Int = 26,
    val numberFontSizeSp: Int = 18,
    val uriFontSizeSp: Int = 14,
    val isBold: Boolean = true,
    val alignment: String = "Center", // Center, Left, Right
    val position: String = "Top-Center", // Top-Center, Middle, Card
    val backgroundMode: String = "Gradient", // Gradient, Blur, Minimal, AMOLED
    val showSipUri: Boolean = true,
    val showAccountName: Boolean = true
)

@Immutable
data class DndConfig(
    val isEnabled: Boolean = false,
    val scheduled: Boolean = false,
    val startHour: Int = 22,
    val startMinute: Int = 0,
    val endHour: Int = 7,
    val endMinute: Int = 0,
    val silenceRingtone: Boolean = true,
    val silenceVibration: Boolean = true,
    val rejectCalls: Boolean = false,
    val allowFavorites: Boolean = true
)

@Immutable
data class ThemeConfig(
    val themeMode: String = "System", // Light, Dark, AMOLED, System, Dynamic, Custom
    val accentColorHex: String = "#5CB82A", // Ringiva official lime green
    val dialPadColorHex: String = "#5CB82A"
)

@Immutable
data class RingtoneConfig(
    // default = the phone's default ringtone; builtin = one of the tones
    // bundled in the app; phone = a sound picked from the phone's own
    // ringtone list (system picker); custom = an audio file the user
    // picked, copied into the app's storage; silent = no sound.
    val source: String = "default",
    val builtinId: String = "chime",
    val phoneUri: String? = null,
    val customName: String? = null,
    val customPath: String? = null // filesDir/ringtones/... (see copyCustomRingtone)
)

class RingivaPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext
            .getSharedPreferences("ringiva_prefs", Context.MODE_PRIVATE)

    companion object {
        @Volatile
        private var INSTANCE: RingivaPreferences? = null

        /**
         * Process-wide singleton (v1.1.25, audit m-14). The old code
         * constructed a fresh RingivaPreferences at 12 sites —
         * including per-second inside the call service — each one
         * re-loading every config from disk and holding its own
         * StateFlows, so instances could disagree. All callers must
         * use getInstance(); the constructor stays public only for
         * source compatibility. Holds no Context (only the
         * SharedPreferences), so it cannot leak an Activity.
         */
        fun getInstance(context: Context): RingivaPreferences =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: RingivaPreferences(context).also { INSTANCE = it }
            }
    }

    // Type-safe getters (audit m-14): a restored/corrupt value of
    // the wrong type falls back to the default instead of throwing
    // ClassCastException and crash-looping every launch.
    private fun safeBoolean(key: String, default: Boolean): Boolean =
        try { safeBoolean(key, default) } catch (_: Throwable) { default }

    private fun safeInt(key: String, default: Int): Int =
        try { safeInt(key, default) } catch (_: Throwable) { default }

    private fun safeFloat(key: String, default: Float): Float =
        try { safeFloat(key, default) } catch (_: Throwable) { default }

    private fun safeString(key: String, default: String?): String? =
        try { safeString(key, default) } catch (_: Throwable) { default }

    private fun safeStringSet(key: String): Set<String> =
        try {
            prefs.getStringSet(key, emptySet())?.toSet() ?: emptySet()
        } catch (_: Throwable) {
            emptySet()
        }

    private val _dialPadConfig = MutableStateFlow(loadDialPadConfig())
    val dialPadConfig: StateFlow<DialPadConfig> = _dialPadConfig.asStateFlow()

    private val _callerIdConfig = MutableStateFlow(loadCallerIdConfig())
    val callerIdConfig: StateFlow<CallerIdConfig> = _callerIdConfig.asStateFlow()

    private val _dndConfig = MutableStateFlow(loadDndConfig())
    val dndConfig: StateFlow<DndConfig> = _dndConfig.asStateFlow()

    // FIX (1.1.19): per-notification ON/OFF switches (Settings →
    // Notifications). All default true — today's behaviour.
    private val _notificationConfig = MutableStateFlow(loadNotificationConfig())
    val notificationConfig: StateFlow<NotificationConfig> = _notificationConfig.asStateFlow()

    private val _themeConfig = MutableStateFlow(loadThemeConfig())
    val themeConfig: StateFlow<ThemeConfig> = _themeConfig.asStateFlow()

    private val _callScreenConfig = MutableStateFlow(loadCallScreenConfig())
    val callScreenConfig: StateFlow<CallScreenConfig> = _callScreenConfig.asStateFlow()

    private val _selectedCountry = MutableStateFlow(loadSelectedCountry())
    val selectedCountry: StateFlow<CountryDialingInfo> = _selectedCountry.asStateFlow()

    // Disabled SIP codecs (by SipCodec.id, e.g. "opus"). The Codecs screen
    // lists only codecs the PJSIP engine reports; this set is what the engine
    // is told to disable (priority 0) via codecSetPriority.
    private val _disabledCodecIds = MutableStateFlow(loadDisabledCodecIds())
    val disabledCodecIds: StateFlow<Set<String>> = _disabledCodecIds.asStateFlow()

    fun setDisabledCodecIds(ids: Set<String>) {
        _disabledCodecIds.value = ids.toSet()
        prefs.edit().putStringSet("codec_disabled_ids", ids.toSet()).apply()
    }

    fun getDisabledCodecIds(): Set<String> = _disabledCodecIds.value

    private fun loadDisabledCodecIds(): Set<String> =
        safeStringSet("codec_disabled_ids")

    // Echo cancellation (PJSIP software EC, Speex AEC). Default ON
    // since 1.1.24 with a route-aware tail (full 200 ms loudspeaker,
    // gentle 80 ms earpiece/wired/Bluetooth — see
    // EchoCancellationPolicy): the old 200 ms-everywhere configuration
    // double-processed TX speech on top of the phone HAL's own
    // AEC/NS/AGC and garbled it, while fully OFF (1.1.23) left a
    // slight echo on Samim's phone. The preference genuinely reaches
    // the engine — SipEngine.setEchoCancellation applies it via
    // AudDevManager.setEcOptions — so the Settings toggle can still
    // turn software EC fully off.
    private val _echoCancellationEnabled = MutableStateFlow(loadEchoCancellationEnabled())
    val echoCancellationEnabled: StateFlow<Boolean> = _echoCancellationEnabled.asStateFlow()

    fun setEchoCancellationEnabled(enabled: Boolean) {
        _echoCancellationEnabled.value = enabled
        prefs.edit().putBoolean("audio_ec_enabled", enabled).apply()
    }

    fun isEchoCancellationEnabled(): Boolean = _echoCancellationEnabled.value

    private fun loadEchoCancellationEnabled(): Boolean {
        // One-time v1.1.24 migration: v1.1.23 reset the saved
        // preference to OFF; Samim ordered echo cancellation ON by
        // default, so reset it to ON once. The user can turn AEC off
        // in Settings → Call Quality afterwards; that choice then
        // sticks (flag already set).
        if (EchoCancellationPolicy.shouldResetPreferenceToOn(
                safeBoolean("aec_default_on_migrated_1124", false)
            )
        ) {
            prefs.edit()
                .putBoolean("audio_ec_enabled", true)
                .putBoolean("aec_default_on_migrated_1124", true)
                .apply()
            return true
        }
        return safeBoolean("audio_ec_enabled", true)
    }

    // Incoming call ringtone (v1.1.9, Settings → Ringtone). The choice
    // genuinely reaches the incoming-call path — VoipCallService reads it
    // and passes the resolved URI to RingtonePlayer.startRinging; Silent
    // means no sound at all. A missing custom file or a bad phone URI
    // falls back to the phone's default ringtone (see resolveRingtoneUri).
    private val _ringtoneConfig = MutableStateFlow(loadRingtoneConfig())
    val ringtoneConfig: StateFlow<RingtoneConfig> = _ringtoneConfig.asStateFlow()

    fun updateRingtoneConfig(config: RingtoneConfig) {
        _ringtoneConfig.value = config
        prefs.edit().apply {
            putString("ring_source", config.source)
            putString("ring_builtin", config.builtinId)
            if (config.phoneUri == null) remove("ring_phone_uri")
            else putString("ring_phone_uri", config.phoneUri)
            if (config.customName == null) remove("ring_custom_name")
            else putString("ring_custom_name", config.customName)
            if (config.customPath == null) remove("ring_custom_path")
            else putString("ring_custom_path", config.customPath)
            apply()
        }
    }

    private fun loadRingtoneConfig(): RingtoneConfig {
        val rawSource = safeString("ring_source", "default") ?: "default"
        val source = if (rawSource in setOf("default", "builtin", "phone", "custom", "silent")) rawSource else "default"
        return RingtoneConfig(
            source = source,
            builtinId = safeString("ring_builtin", "chime") ?: "chime",
            phoneUri = safeString("ring_phone_uri", null),
            customName = safeString("ring_custom_name", null),
            customPath = safeString("ring_custom_path", null)
        )
    }

    // One-time v1.1.9 favourites migration: clear every favourite once.
    // The only favourites that ever existed came from the phone's
    // STARRED sync — the user never starred anything inside Ringiva —
    // so after the migration Favourites starts EMPTY, as he asked.
    fun isFavoriteAutoMigrationDone(): Boolean =
        safeBoolean("fav_migrated_no_autofav", false)

    fun markFavoriteAutoMigrationDone() {
        prefs.edit().putBoolean("fav_migrated_no_autofav", true).apply()
    }

    // One-time v1.1.19 repair: clear the wrong contact name from history
    // rows written by the partial-dial bug (a contact's name stored with
    // only a prefix of the contact's number, e.g. "Rumi" / "9775").
    fun isHistoryNameRepairDone(): Boolean =
        safeBoolean("history_name_repair_1119", false)

    fun markHistoryNameRepairDone() {
        prefs.edit().putBoolean("history_name_repair_1119", true).apply()
    }

    // Dialpad
    fun updateDialPadConfig(rawConfig: DialPadConfig) {
        val config = sanitizeDialPadConfig(rawConfig)
        _dialPadConfig.value = config
        prefs.edit().apply {
            putString("dp_preset", config.preset)
            putInt("dp_btn_size", config.buttonSizeDp)
            putInt("dp_spacing", config.spacingDp)
            putInt("dp_radius", config.cornerRadiusDp)
            putInt("dp_num_size", config.numberFontSizeSp)
            putInt("dp_let_size", config.letterFontSizeSp)
            putBoolean("dp_bold", config.isBold)
            putBoolean("dp_haptic", config.hapticFeedback)
            putBoolean("dp_sound", config.buttonSound)
            putBoolean("dp_anim", config.animatedPress)
            putString("dp_bg_style", config.backgroundStyle)
            putFloat("dp_alpha", config.transparencyAlpha)
            putString("dp_density", config.density)
            apply()
        }
    }

    private fun loadDialPadConfig(): DialPadConfig {
        var config = DialPadConfig(
            preset = safeString("dp_preset", "Vivo Stock") ?: "Vivo Stock",
            buttonSizeDp = safeInt("dp_btn_size", 58),
            spacingDp = safeInt("dp_spacing", 12),
            cornerRadiusDp = safeInt("dp_radius", 8),
            numberFontSizeSp = safeInt("dp_num_size", 28),
            letterFontSizeSp = safeInt("dp_let_size", 7),
            isBold = safeBoolean("dp_bold", true),
            hapticFeedback = safeBoolean("dp_haptic", true),
            buttonSound = safeBoolean("dp_sound", true),
            animatedPress = safeBoolean("dp_anim", true),
            backgroundStyle = safeString("dp_bg_style", "Flat") ?: "Flat",
            transparencyAlpha = safeFloat("dp_alpha", 1.0f),
            density = safeString("dp_density", "Compact") ?: "Compact"
        )
        // One-time Steel Pro migration (REQUIRED for existing installs):
        // changing defaults alone does not change a phone that already
        // has the old 72/14/36 "Ringiva Premium" values stored. If the
        // stored config is exactly the old defaults, switch it to Steel
        // Pro and persist it. Any value differing from the old defaults
        // means the user customised it — leave it untouched. Runs once,
        // guarded by dp_migrated_steelpro.
        if (!safeBoolean("dp_migrated_steelpro", false)) {
            val editor = prefs.edit().putBoolean("dp_migrated_steelpro", true)
            val isOldDefault = config.preset == "Ringiva Premium" &&
                config.buttonSizeDp == 72 &&
                config.spacingDp == 14 &&
                config.cornerRadiusDp == 36 &&
                config.numberFontSizeSp == 28 &&
                config.letterFontSizeSp == 11
            if (isOldDefault) {
                val steel = config.copy(
                    preset = "Steel Pro",
                    buttonSizeDp = 58,
                    spacingDp = 12,
                    cornerRadiusDp = 18,
                    numberFontSizeSp = 26,
                    letterFontSizeSp = 10,
                    density = "Compact"
                )
                editor.putString("dp_preset", steel.preset)
                    .putInt("dp_btn_size", steel.buttonSizeDp)
                    .putInt("dp_spacing", steel.spacingDp)
                    .putInt("dp_radius", steel.cornerRadiusDp)
                    .putInt("dp_num_size", steel.numberFontSizeSp)
                    .putInt("dp_let_size", steel.letterFontSizeSp)
                    .putString("dp_density", steel.density)
                config = steel
            }
            editor.apply()
        }
        // One-time Vivo Stock migration (v1.1.4) — same pattern as Steel
        // Pro above: existing installs that still have the Steel Pro
        // defaults stored (58/12/18, 26/10, Filled) switch to the Vivo
        // Stock preset once. Any value differing from the Steel Pro
        // defaults means the user customised it — leave it untouched.
        // Runs once, guarded by dp_migrated_vivo_stock.
        if (!safeBoolean("dp_migrated_vivo_stock", false)) {
            val editor = prefs.edit().putBoolean("dp_migrated_vivo_stock", true)
            val isSteelDefault = config.preset == "Steel Pro" &&
                config.buttonSizeDp == 58 &&
                config.spacingDp == 12 &&
                config.cornerRadiusDp == 18 &&
                config.numberFontSizeSp == 26 &&
                config.letterFontSizeSp == 10 &&
                config.backgroundStyle == "Filled"
            if (isSteelDefault) {
                val vivo = config.copy(
                    preset = "Vivo Stock",
                    buttonSizeDp = 58,
                    spacingDp = 12,
                    cornerRadiusDp = 8,
                    numberFontSizeSp = 28,
                    letterFontSizeSp = 7,
                    backgroundStyle = "Flat",
                    density = "Compact"
                )
                editor.putString("dp_preset", vivo.preset)
                    .putInt("dp_btn_size", vivo.buttonSizeDp)
                    .putInt("dp_spacing", vivo.spacingDp)
                    .putInt("dp_radius", vivo.cornerRadiusDp)
                    .putInt("dp_num_size", vivo.numberFontSizeSp)
                    .putInt("dp_let_size", vivo.letterFontSizeSp)
                    .putString("dp_bg_style", vivo.backgroundStyle)
                    .putString("dp_density", vivo.density)
                config = vivo
            }
            editor.apply()
        }
        return sanitizeDialPadConfig(config)
    }

    private fun sanitizeDialPadConfig(config: DialPadConfig): DialPadConfig =
        config.copy(
            preset = PreferenceSanitizer.validText(config.preset, "Vivo Stock", 64),
            buttonSizeDp = PreferenceSanitizer.dialButtonSizeDp(config.buttonSizeDp),
            spacingDp = PreferenceSanitizer.dialSpacingDp(config.spacingDp),
            cornerRadiusDp = PreferenceSanitizer.dialCornerRadiusDp(config.cornerRadiusDp),
            numberFontSizeSp = PreferenceSanitizer.dialNumberFontSp(config.numberFontSizeSp),
            letterFontSizeSp = PreferenceSanitizer.dialLetterFontSp(config.letterFontSizeSp),
            backgroundStyle = PreferenceSanitizer.validChoice(
                config.backgroundStyle,
                setOf("Flat", "Filled", "Glass", "Outlined", "Glyph"),
                "Flat"
            ),
            transparencyAlpha = PreferenceSanitizer.clampAlpha(config.transparencyAlpha),
            density = PreferenceSanitizer.validChoice(
                config.density,
                setOf("Compact", "Comfortable", "Spacious"),
                "Compact"
            )
        )

    // Caller ID
    fun updateCallerIdConfig(rawConfig: CallerIdConfig) {
        val config = sanitizeCallerIdConfig(rawConfig)
        _callerIdConfig.value = config
        prefs.edit().apply {
            putString("cid_preset", config.preset)
            putBoolean("cid_fullscreen", config.isFullScreen)
            putInt("cid_name_size", config.nameFontSizeSp)
            putInt("cid_num_size", config.numberFontSizeSp)
            putInt("cid_uri_size", config.uriFontSizeSp)
            putBoolean("cid_bold", config.isBold)
            putString("cid_align", config.alignment)
            putString("cid_pos", config.position)
            putString("cid_bg", config.backgroundMode)
            putBoolean("cid_show_uri", config.showSipUri)
            putBoolean("cid_show_acc", config.showAccountName)
            apply()
        }
    }

    private fun loadCallerIdConfig(): CallerIdConfig {
        return CallerIdConfig(
            preset = safeString("cid_preset", "Ringiva Modern") ?: "Ringiva Modern",
            isFullScreen = safeBoolean("cid_fullscreen", true),
            nameFontSizeSp = safeInt("cid_name_size", 26),
            numberFontSizeSp = safeInt("cid_num_size", 18),
            uriFontSizeSp = safeInt("cid_uri_size", 14),
            isBold = safeBoolean("cid_bold", true),
            alignment = safeString("cid_align", "Center") ?: "Center",
            position = safeString("cid_pos", "Top-Center") ?: "Top-Center",
            backgroundMode = safeString("cid_bg", "Gradient") ?: "Gradient",
            showSipUri = safeBoolean("cid_show_uri", true),
            showAccountName = safeBoolean("cid_show_acc", true)
        ).let { sanitizeCallerIdConfig(it) }
    }

    private fun sanitizeCallerIdConfig(config: CallerIdConfig): CallerIdConfig =
        config.copy(
            preset = PreferenceSanitizer.validText(config.preset, "Ringiva Modern", 64),
            nameFontSizeSp = PreferenceSanitizer.callerIdFontSp(config.nameFontSizeSp),
            numberFontSizeSp = PreferenceSanitizer.callerIdFontSp(config.numberFontSizeSp),
            uriFontSizeSp = PreferenceSanitizer.callerIdFontSp(config.uriFontSizeSp),
            alignment = PreferenceSanitizer.validChoice(
                config.alignment, setOf("Center", "Left", "Right"), "Center"
            ),
            position = PreferenceSanitizer.validChoice(
                config.position, setOf("Top-Center", "Middle", "Card"), "Top-Center"
            ),
            backgroundMode = PreferenceSanitizer.validChoice(
                config.backgroundMode,
                setOf("Gradient", "Blur", "Minimal", "AMOLED"),
                "Gradient"
            )
        )

    // DND
    fun updateDndConfig(rawConfig: DndConfig) {
        val config = sanitizeDndConfig(rawConfig)
        _dndConfig.value = config
        prefs.edit().apply {
            putBoolean("dnd_enabled", config.isEnabled)
            putBoolean("dnd_sched", config.scheduled)
            putInt("dnd_sh", config.startHour)
            putInt("dnd_sm", config.startMinute)
            putInt("dnd_eh", config.endHour)
            putInt("dnd_em", config.endMinute)
            putBoolean("dnd_ring", config.silenceRingtone)
            putBoolean("dnd_vib", config.silenceVibration)
            putBoolean("dnd_reject", config.rejectCalls)
            putBoolean("dnd_fav", config.allowFavorites)
            apply()
        }
    }

    private fun loadDndConfig(): DndConfig {
        return DndConfig(
            isEnabled = safeBoolean("dnd_enabled", false),
            scheduled = safeBoolean("dnd_sched", false),
            startHour = safeInt("dnd_sh", 22),
            startMinute = safeInt("dnd_sm", 0),
            endHour = safeInt("dnd_eh", 7),
            endMinute = safeInt("dnd_em", 0),
            silenceRingtone = safeBoolean("dnd_ring", true),
            silenceVibration = safeBoolean("dnd_vib", true),
            rejectCalls = safeBoolean("dnd_reject", false),
            allowFavorites = safeBoolean("dnd_fav", true)
        ).let { sanitizeDndConfig(it) }
    }

    private fun sanitizeDndConfig(config: DndConfig): DndConfig =
        config.copy(
            startHour = PreferenceSanitizer.clampHour(config.startHour),
            startMinute = PreferenceSanitizer.clampMinute(config.startMinute),
            endHour = PreferenceSanitizer.clampHour(config.endHour),
            endMinute = PreferenceSanitizer.clampMinute(config.endMinute)
        )

    // FIX (1.1.19): Notifications toggles. Defaults are all true —
    // exactly today's behaviour; nothing changes until the user flips
    // a switch in Settings → Notifications.
    fun updateNotificationConfig(config: NotificationConfig) {
        _notificationConfig.value = config
        prefs.edit().apply {
            putBoolean("notif_incoming", config.incomingCall)
            putBoolean("notif_active", config.activeCall)
            putBoolean("notif_silenced", config.silencedCall)
            putBoolean("notif_service", config.backgroundService)
            apply()
        }
    }

    private fun loadNotificationConfig(): NotificationConfig {
        return NotificationConfig(
            incomingCall = safeBoolean("notif_incoming", true),
            activeCall = safeBoolean("notif_active", true),
            silencedCall = safeBoolean("notif_silenced", true),
            backgroundService = safeBoolean("notif_service", true)
        )
    }

    // Theme
    fun updateThemeConfig(rawConfig: ThemeConfig) {
        val config = sanitizeThemeConfig(rawConfig)
        _themeConfig.value = config
        prefs.edit().apply {
            putString("theme_mode", config.themeMode)
            putString("theme_accent", config.accentColorHex)
            putString("theme_dp_color", config.dialPadColorHex)
            apply()
        }
    }

    private fun loadThemeConfig(): ThemeConfig {
        return ThemeConfig(
            themeMode = safeString("theme_mode", "System") ?: "System",
            accentColorHex = safeString("theme_accent", "#5CB82A") ?: "#5CB82A",
            dialPadColorHex = safeString("theme_dp_color", "#5CB82A") ?: "#5CB82A"
        ).let { sanitizeThemeConfig(it) }
    }

    private fun sanitizeThemeConfig(config: ThemeConfig): ThemeConfig =
        config.copy(
            themeMode = PreferenceSanitizer.validChoice(
                config.themeMode,
                setOf("Light", "Dark", "AMOLED", "System", "Dynamic", "Custom"),
                "System"
            ),
            accentColorHex = PreferenceSanitizer.validColorHex(
                config.accentColorHex, "#5CB82A"
            ),
            dialPadColorHex = PreferenceSanitizer.validColorHex(
                config.dialPadColorHex, "#5CB82A"
            )
        )

    // Country & International Dialing
    fun updateSelectedCountry(country: CountryDialingInfo) {
        _selectedCountry.value = country
        prefs.edit().apply {
            putString("country_iso", country.isoCode)
            putString("country_name", country.countryName)
            putString("country_dial_code", country.dialCode)
            putString("country_flag", country.flagEmoji)
            putBoolean("country_manually_selected", true)
            apply()
        }
    }

    fun resetToDefaultCountry() {
        val def = CountryDialingHelper.DEFAULT_COUNTRY
        _selectedCountry.value = def
        prefs.edit().apply {
            putString("country_iso", def.isoCode)
            putString("country_name", def.countryName)
            putString("country_dial_code", def.dialCode)
            putString("country_flag", def.flagEmoji)
            putBoolean("country_manually_selected", false)
            apply()
        }
    }

    private fun loadSelectedCountry(): CountryDialingInfo {
        val manuallySelected = safeBoolean("country_manually_selected", false)
        if (!manuallySelected) {
            return CountryDialingHelper.DEFAULT_COUNTRY
        }
        val iso = PreferenceSanitizer.validText(safeString("country_iso", "IN"), "IN", 8)
        val name = PreferenceSanitizer.validText(safeString("country_name", "India"), "India", 64)
        val dial = PreferenceSanitizer.validText(safeString("country_dial_code", "+91"), "+91", 8)
        val flag = PreferenceSanitizer.validText(safeString("country_flag", "🇮🇳"), "🇮🇳", 16)
        return CountryDialingInfo(iso, name, dial, flag)
    }

    // Call Screen Studio (v1.1.7: preset holds the design id; old
    // preset names migrate to design ids on load)
    fun updateCallScreenConfig(config: CallScreenConfig) {
        _callScreenConfig.value = config
        prefs.edit().apply {
            putString("cs_preset", config.preset)
            putString("cs_bg_type", config.backgroundType)
            putString("cs_solid_color", config.solidColorHex)
            putString("cs_gradient_id", config.gradientId)
            putString("cs_custom_image_uri", config.customImageUri)
            putString("cs_btn_shape", config.buttonShape)
            putString("cs_avatar_style", config.avatarStyle)
            putString("cs_accent_hex", config.accentColorHex)
            putString("cs_text_hex", config.textColorHex)
            putBoolean("cs_show_banner", config.showAccountBanner)
            putBoolean("cs_show_sip_uri", config.showSipUri)
            putString("cs_name_size", config.nameSize)
            putString("cs_gesture_override", config.gestureOverride)
            apply()
        }
    }

    private fun loadCallScreenConfig(): CallScreenConfig {
        val rawPreset = safeString("cs_preset", "vivo") ?: "vivo"
        // Migrate old preset names ("Vivo", "OPPO", ...) to design ids.
        val preset = if (CallScreenDesigns.ALL.any { it.id == rawPreset }) rawPreset
            else CallScreenDesigns.idForOldPreset(rawPreset)
        val defaultForPreset = CallScreenConfig.forDesign(preset)
        return CallScreenConfig(
            preset = preset,
            backgroundType = PreferenceSanitizer.validChoice(
                safeString("cs_bg_type", defaultForPreset.backgroundType),
                setOf("Gradient", "Solid", "Image"),
                defaultForPreset.backgroundType
            ),
            solidColorHex = safeString("cs_solid_color", defaultForPreset.solidColorHex) ?: defaultForPreset.solidColorHex,
            gradientId = safeString("cs_gradient_id", defaultForPreset.gradientId) ?: defaultForPreset.gradientId,
            customImageUri = safeString("cs_custom_image_uri", null),
            buttonShape = safeString("cs_btn_shape", defaultForPreset.buttonShape) ?: defaultForPreset.buttonShape,
            avatarStyle = safeString("cs_avatar_style", defaultForPreset.avatarStyle) ?: defaultForPreset.avatarStyle,
            accentColorHex = safeString("cs_accent_hex", defaultForPreset.accentColorHex) ?: defaultForPreset.accentColorHex,
            textColorHex = safeString("cs_text_hex", defaultForPreset.textColorHex) ?: defaultForPreset.textColorHex,
            showAccountBanner = safeBoolean("cs_show_banner", defaultForPreset.showAccountBanner),
            showSipUri = safeBoolean("cs_show_sip_uri", defaultForPreset.showSipUri),
            nameSize = PreferenceSanitizer.validChoice(
                safeString("cs_name_size", "M"), setOf("S", "M", "L"), "M"
            ),
            gestureOverride = safeString("cs_gesture_override", "") ?: ""
        )
    }
}

