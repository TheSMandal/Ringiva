package app.netlify.ringiva.data.preferences

/** The six in-call controls. Every design shows exactly these six, in
 *  its own real order, in both Outgoing and Active states (user rule,
 *  2026-12-02: exactly 6 buttons, no more, no fewer). */
enum class CallControl {
    MUTE, KEYPAD, SPEAKER, HOLD, RECORD, CONTACTS
}

/** How the incoming call is answered on this design's real stock panel. */
enum class CallGesture {
    SWIPE_UP,      // drag / swipe up to answer (Vivo, Realme, Motorola, Sony, ASUS, Nokia, Tecno, Infinix, Lenovo, HTC)
    DRAG_UP,       // drag the green phone icon up (Oppo ColorOS)
    PILL_H,        // horizontal pill: drag right to answer, left to decline (Google Pixel, Xiaomi)
    SLIDER,        // slide-to-answer thumb (iPhone iOS)
    DRAG_CENTRE,   // drag the Answer icon to the centre circle (Samsung One UI)
    DRAG_H,        // drag right to answer, left to reject (Huawei HarmonyOS, Honor MagicOS)
    TWO_BUTTONS,   // tap ANSWER / DECLINE (Nothing OS)
    ANY_DIR        // swipe the Answer icon in any direction (LG UX)
}

/** How the six controls are laid out in a state. */
enum class CallArrangement {
    CIRCLES_3X2,   // 3 columns x 2 rows of circles (gallery circ33)
    CIRCLES_2COL,  // 2 columns x 3 rows of circles (gallery circ25)
    PILLS_3X2,     // 3 columns x 2 rows of pills (gallery pill33)
    FROSTED_3X2,   // 3 columns x 2 rows of frosted translucent circles (gallery frost33)
    BOTTOM_SHEET   // controls inside a rounded bottom sheet (gallery sheet4)
}

enum class EndButtonStyle { CIRCLE, PILL }

/** One stock calling panel from the gallery (call-screens.html /
 *  gen-callscreens.py). Tokens are the gallery's measured values:
 *  bgTop/bgBottom are the two stops of the design's background
 *  gradient (solid backgrounds use the same colour twice). */
data class CallScreenDesign(
    val id: String,
    val brand: String,
    val os: String,
    val gesture: CallGesture,
    val arrangementActive: CallArrangement,
    val arrangementOutgoing: CallArrangement,
    val buttonOrder: List<CallControl>,
    val endStyle: EndButtonStyle,
    val bgTopHex: String,
    val bgBottomHex: String,
    val fgHex: String,
    val subHex: String,
    val accentHex: String,
    val declineHex: String,
    val brandHex: String,
    val nameSizeSp: Float,
    val isLight: Boolean = false,
    val isMono: Boolean = false,
    val hasHdBadge: Boolean = false,
    val note: String = ""
)

object CallScreenDesigns {
    private val MUTE = CallControl.MUTE
    private val KEYPAD = CallControl.KEYPAD
    private val SPEAKER = CallControl.SPEAKER
    private val HOLD = CallControl.HOLD
    private val RECORD = CallControl.RECORD
    private val CONTACTS = CallControl.CONTACTS

    val ALL: List<CallScreenDesign> = listOf(
        CallScreenDesign(
            id = "vivo", brand = "Vivo", os = "OriginOS",
            gesture = CallGesture.SWIPE_UP,
            arrangementActive = CallArrangement.CIRCLES_3X2,
            arrangementOutgoing = CallArrangement.CIRCLES_3X2,
            buttonOrder = listOf(MUTE, KEYPAD, SPEAKER, HOLD, RECORD, CONTACTS),
            endStyle = EndButtonStyle.CIRCLE,
            bgTopHex = "#101018", bgBottomHex = "#23232F",
            fgHex = "#FFFFFF", subHex = "#A1A1AA",
            accentHex = "#41C364", declineHex = "#EF4444", brandHex = "#41C364",
            nameSizeSp = 26f, hasHdBadge = true,
            note = "Stock OriginOS: HD + timer at top; in-call grid Mute/Keypad/Speaker, Hold/Record/Contacts."
        ),
        CallScreenDesign(
            id = "oppo", brand = "Oppo", os = "ColorOS",
            gesture = CallGesture.DRAG_UP,
            arrangementActive = CallArrangement.CIRCLES_3X2,
            arrangementOutgoing = CallArrangement.CIRCLES_3X2,
            buttonOrder = listOf(RECORD, HOLD, MUTE, CONTACTS, SPEAKER, KEYPAD),
            endStyle = EndButtonStyle.CIRCLE,
            bgTopHex = "#062A2A", bgBottomHex = "#0B3F3A",
            fgHex = "#FFFFFF", subHex = "#99F6E4",
            accentHex = "#2DD4BF", declineHex = "#F87171", brandHex = "#2DD4BF",
            nameSizeSp = 26f,
            note = "Stock ColorOS: in-call grid Record/Hold/Mute, Contacts/Speaker/Keypad (ColorOS 17 demo)."
        ),
        CallScreenDesign(
            id = "realme", brand = "Realme", os = "Realme UI",
            gesture = CallGesture.SWIPE_UP,
            arrangementActive = CallArrangement.CIRCLES_3X2,
            arrangementOutgoing = CallArrangement.PILLS_3X2,
            buttonOrder = listOf(MUTE, KEYPAD, SPEAKER, RECORD, HOLD, CONTACTS),
            endStyle = EndButtonStyle.CIRCLE,
            bgTopHex = "#161616", bgBottomHex = "#262200",
            fgHex = "#FFFFFF", subHex = "#D4D4D4",
            accentHex = "#FACC15", declineHex = "#EF4444", brandHex = "#FACC15",
            nameSizeSp = 26f,
            note = "Stock Realme UI (ColorOS lineage): in-call grid Mute/Keypad/Speaker, Record/Hold/Contacts."
        ),
        CallScreenDesign(
            id = "motorola", brand = "Motorola", os = "Stock Android",
            gesture = CallGesture.SWIPE_UP,
            arrangementActive = CallArrangement.CIRCLES_2COL,
            arrangementOutgoing = CallArrangement.CIRCLES_3X2,
            buttonOrder = listOf(KEYPAD, MUTE, SPEAKER, HOLD, RECORD, CONTACTS),
            endStyle = EndButtonStyle.CIRCLE,
            bgTopHex = "#121826", bgBottomHex = "#1E293B",
            fgHex = "#FFFFFF", subHex = "#94A3B8",
            accentHex = "#3B82F6", declineHex = "#EF4444", brandHex = "#3B82F6",
            nameSizeSp = 26f,
            note = "Stock Android: Google Phone base — bottom-sheet in-call controls (Keypad/Mute/Speaker; Hold/Record/Contacts)."
        ),
        CallScreenDesign(
            id = "google", brand = "Google", os = "Pixel",
            gesture = CallGesture.PILL_H,
            arrangementActive = CallArrangement.BOTTOM_SHEET,
            arrangementOutgoing = CallArrangement.CIRCLES_3X2,
            buttonOrder = listOf(KEYPAD, MUTE, SPEAKER, HOLD, RECORD, CONTACTS),
            endStyle = EndButtonStyle.PILL,
            bgTopHex = "#1C1B1F", bgBottomHex = "#2B2930",
            fgHex = "#E6E1E5", subHex = "#CAC4D0",
            accentHex = "#34A853", declineHex = "#EA4335", brandHex = "#8AB4F8",
            nameSizeSp = 26f,
            note = "Stock Pixel / Phone by Google v98+: bottom-sheet in-call controls — Keypad, Mute, Speaker; Hold, Record, Contacts."
        ),
        CallScreenDesign(
            id = "iphone", brand = "iPhone", os = "iOS",
            gesture = CallGesture.SLIDER,
            arrangementActive = CallArrangement.FROSTED_3X2,
            arrangementOutgoing = CallArrangement.FROSTED_3X2,
            buttonOrder = listOf(MUTE, KEYPAD, SPEAKER, CONTACTS, HOLD, RECORD),
            endStyle = EndButtonStyle.PILL,
            bgTopHex = "#3F3F46", bgBottomHex = "#18181B",
            fgHex = "#FFFFFF", subHex = "#E4E4E7",
            accentHex = "#34C759", declineHex = "#FF3B30", brandHex = "#FFFFFF",
            nameSizeSp = 30f,
            note = "Stock iOS: slide to answer; in-call 2x3 frosted grid Mute/Keypad/Speaker, Contacts/Hold/Record."
        ),
        CallScreenDesign(
            id = "samsung", brand = "Samsung", os = "One UI",
            gesture = CallGesture.DRAG_CENTRE,
            arrangementActive = CallArrangement.CIRCLES_3X2,
            arrangementOutgoing = CallArrangement.CIRCLES_2COL,
            buttonOrder = listOf(SPEAKER, MUTE, KEYPAD, HOLD, RECORD, CONTACTS),
            endStyle = EndButtonStyle.CIRCLE,
            bgTopHex = "#0D1B2E", bgBottomHex = "#16294A",
            fgHex = "#FFFFFF", subHex = "#93C5FD",
            accentHex = "#34C759", declineHex = "#FF3B30", brandHex = "#38BDF8",
            nameSizeSp = 26f,
            note = "Stock One UI: in-call Speaker/Mute/Keypad, Hold/Record/Contacts (Samsung user manual)."
        ),
        CallScreenDesign(
            id = "oneplus", brand = "OnePlus", os = "OxygenOS",
            gesture = CallGesture.SWIPE_UP,
            arrangementActive = CallArrangement.CIRCLES_3X2,
            arrangementOutgoing = CallArrangement.PILLS_3X2,
            buttonOrder = listOf(MUTE, KEYPAD, SPEAKER, HOLD, RECORD, CONTACTS),
            endStyle = EndButtonStyle.PILL,
            bgTopHex = "#0F0F0F", bgBottomHex = "#2A0A0E",
            fgHex = "#FFFFFF", subHex = "#FCA5A5",
            accentHex = "#EB0028", declineHex = "#EF4444", brandHex = "#EB0028",
            nameSizeSp = 26f,
            note = "Stock OxygenOS: Speaker, Keypad, Mute, Hold, Record, Contacts (OnePlus 8 / Nord manual)."
        ),
        CallScreenDesign(
            id = "xiaomi", brand = "Xiaomi", os = "HyperOS",
            gesture = CallGesture.PILL_H,
            arrangementActive = CallArrangement.PILLS_3X2,
            arrangementOutgoing = CallArrangement.CIRCLES_3X2,
            buttonOrder = listOf(MUTE, KEYPAD, SPEAKER, RECORD, HOLD, CONTACTS),
            endStyle = EndButtonStyle.PILL,
            bgTopHex = "#141414", bgBottomHex = "#2B1A08",
            fgHex = "#FFFFFF", subHex = "#FDBA74",
            accentHex = "#FF6900", declineHex = "#EF4444", brandHex = "#FF6900",
            nameSizeSp = 26f,
            note = "Stock HyperOS: left/right swipe; in-call Mute/Keypad/Speaker, Record/Hold/Contacts."
        ),
        CallScreenDesign(
            id = "huawei", brand = "Huawei", os = "HarmonyOS",
            gesture = CallGesture.DRAG_H,
            arrangementActive = CallArrangement.CIRCLES_3X2,
            arrangementOutgoing = CallArrangement.FROSTED_3X2,
            buttonOrder = listOf(RECORD, HOLD, MUTE, SPEAKER, KEYPAD, CONTACTS),
            endStyle = EndButtonStyle.CIRCLE,
            bgTopHex = "#0A1628", bgBottomHex = "#12294D",
            fgHex = "#FFFFFF", subHex = "#93C5FD",
            accentHex = "#22C55E", declineHex = "#EF4444", brandHex = "#0E7CEB",
            nameSizeSp = 26f,
            note = "Stock HarmonyOS: in-call Speaker, Keypad, End + Record/Hold/Mute, Contacts (Huawei support)."
        ),
        CallScreenDesign(
            id = "nothing", brand = "Nothing", os = "Nothing OS",
            gesture = CallGesture.TWO_BUTTONS,
            arrangementActive = CallArrangement.CIRCLES_3X2,
            arrangementOutgoing = CallArrangement.BOTTOM_SHEET,
            buttonOrder = listOf(KEYPAD, MUTE, SPEAKER, HOLD, RECORD, CONTACTS),
            endStyle = EndButtonStyle.CIRCLE,
            bgTopHex = "#000000", bgBottomHex = "#000000",
            fgHex = "#FFFFFF", subHex = "#A3A3A3",
            accentHex = "#D6001C", declineHex = "#D6001C", brandHex = "#FFFFFF",
            nameSizeSp = 24f, isMono = true,
            note = "Stock: Google Phone dialer base + Nothing dot-matrix type; tap ANSWER / DECLINE."
        ),
        CallScreenDesign(
            id = "sony", brand = "Sony", os = "Xperia",
            gesture = CallGesture.SWIPE_UP,
            arrangementActive = CallArrangement.BOTTOM_SHEET,
            arrangementOutgoing = CallArrangement.CIRCLES_2COL,
            buttonOrder = listOf(KEYPAD, MUTE, SPEAKER, HOLD, RECORD, CONTACTS),
            endStyle = EndButtonStyle.CIRCLE,
            bgTopHex = "#0A0F1E", bgBottomHex = "#131C33",
            fgHex = "#FFFFFF", subHex = "#94A3B8",
            accentHex = "#3B82F6", declineHex = "#EF4444", brandHex = "#3B82F6",
            nameSizeSp = 26f,
            note = "Google Phone base in Xperia navy (exact panel not separately verified)."
        ),
        CallScreenDesign(
            id = "honor", brand = "Honor", os = "MagicOS",
            gesture = CallGesture.DRAG_H,
            arrangementActive = CallArrangement.FROSTED_3X2,
            arrangementOutgoing = CallArrangement.CIRCLES_3X2,
            buttonOrder = listOf(RECORD, HOLD, MUTE, SPEAKER, KEYPAD, CONTACTS),
            endStyle = EndButtonStyle.CIRCLE,
            bgTopHex = "#17102A", bgBottomHex = "#2A1650",
            fgHex = "#FFFFFF", subHex = "#C4B5FD",
            accentHex = "#22C55E", declineHex = "#EF4444", brandHex = "#8B5CF6",
            nameSizeSp = 26f,
            note = "Stock MagicOS (Huawei lineage): drag right/left; in-call Record/Hold/Mute, Speaker/Keypad/Contacts."
        ),
        CallScreenDesign(
            id = "asus", brand = "ASUS", os = "ZenUI",
            gesture = CallGesture.SWIPE_UP,
            arrangementActive = CallArrangement.PILLS_3X2,
            arrangementOutgoing = CallArrangement.CIRCLES_3X2,
            buttonOrder = listOf(MUTE, KEYPAD, SPEAKER, RECORD, HOLD, CONTACTS),
            endStyle = EndButtonStyle.CIRCLE,
            bgTopHex = "#0A1A2F", bgBottomHex = "#123A5C",
            fgHex = "#FFFFFF", subHex = "#93C5FD",
            accentHex = "#2563EB", declineHex = "#EF4444", brandHex = "#2563EB",
            nameSizeSp = 26f,
            note = "Stock-Android swipe-up panel in ZenUI blue (exact panel not separately verified)."
        ),
        CallScreenDesign(
            id = "nokia", brand = "Nokia", os = "HMD",
            gesture = CallGesture.SWIPE_UP,
            arrangementActive = CallArrangement.CIRCLES_2COL,
            arrangementOutgoing = CallArrangement.BOTTOM_SHEET,
            buttonOrder = listOf(KEYPAD, MUTE, SPEAKER, HOLD, RECORD, CONTACTS),
            endStyle = EndButtonStyle.CIRCLE,
            bgTopHex = "#F8FAFC", bgBottomHex = "#F8FAFC",
            fgHex = "#0F172A", subHex = "#64748B",
            accentHex = "#12418F", declineHex = "#DC2626", brandHex = "#12418F",
            nameSizeSp = 26f, isLight = true,
            note = "Android One: Google Phone base, light panel (exact panel not separately verified)."
        ),
        CallScreenDesign(
            id = "tecno", brand = "Tecno", os = "HiOS",
            gesture = CallGesture.SWIPE_UP,
            arrangementActive = CallArrangement.CIRCLES_3X2,
            arrangementOutgoing = CallArrangement.CIRCLES_3X2,
            buttonOrder = listOf(MUTE, KEYPAD, SPEAKER, RECORD, HOLD, CONTACTS),
            endStyle = EndButtonStyle.CIRCLE,
            bgTopHex = "#3B0764", bgBottomHex = "#0F766E",
            fgHex = "#FFFFFF", subHex = "#DDD6FE",
            accentHex = "#22C55E", declineHex = "#EF4444", brandHex = "#A78BFA",
            nameSizeSp = 26f,
            note = "Stock-Android swipe-up panel, HiOS gradient (exact panel not separately verified)."
        ),
        CallScreenDesign(
            id = "infinix", brand = "Infinix", os = "XOS",
            gesture = CallGesture.SWIPE_UP,
            arrangementActive = CallArrangement.CIRCLES_3X2,
            arrangementOutgoing = CallArrangement.CIRCLES_2COL,
            buttonOrder = listOf(MUTE, KEYPAD, SPEAKER, RECORD, HOLD, CONTACTS),
            endStyle = EndButtonStyle.CIRCLE,
            bgTopHex = "#06110B", bgBottomHex = "#0B2E1D",
            fgHex = "#FFFFFF", subHex = "#86EFAC",
            accentHex = "#16A34A", declineHex = "#EF4444", brandHex = "#22C55E",
            nameSizeSp = 26f,
            note = "Stock-Android swipe-up panel in XOS green (exact panel not separately verified)."
        ),
        CallScreenDesign(
            id = "lenovo", brand = "Lenovo", os = "ZUI",
            gesture = CallGesture.SWIPE_UP,
            arrangementActive = CallArrangement.CIRCLES_3X2,
            arrangementOutgoing = CallArrangement.PILLS_3X2,
            buttonOrder = listOf(MUTE, KEYPAD, SPEAKER, HOLD, RECORD, CONTACTS),
            endStyle = EndButtonStyle.CIRCLE,
            bgTopHex = "#0B0F14", bgBottomHex = "#16202C",
            fgHex = "#FFFFFF", subHex = "#94A3B8",
            accentHex = "#3B82F6", declineHex = "#EF4444", brandHex = "#3B82F6",
            nameSizeSp = 26f,
            note = "Stock-Android swipe-up panel in ZUI dark (exact panel not separately verified)."
        ),
        CallScreenDesign(
            id = "lg", brand = "LG", os = "LG UX",
            gesture = CallGesture.ANY_DIR,
            arrangementActive = CallArrangement.PILLS_3X2,
            arrangementOutgoing = CallArrangement.CIRCLES_3X2,
            buttonOrder = listOf(MUTE, KEYPAD, SPEAKER, HOLD, RECORD, CONTACTS),
            endStyle = EndButtonStyle.CIRCLE,
            bgTopHex = "#101418", bgBottomHex = "#232A31",
            fgHex = "#FFFFFF", subHex = "#CBD5E1",
            accentHex = "#22C55E", declineHex = "#EF4444", brandHex = "#A50034",
            nameSizeSp = 26f,
            note = "Stock LG UX: swipe Answer any direction; in-call Hold/Mute/Speaker, Contacts/Keypad/Record (LG manual)."
        ),
        CallScreenDesign(
            id = "htc", brand = "HTC", os = "Sense",
            gesture = CallGesture.SWIPE_UP,
            arrangementActive = CallArrangement.FROSTED_3X2,
            arrangementOutgoing = CallArrangement.CIRCLES_3X2,
            buttonOrder = listOf(MUTE, KEYPAD, SPEAKER, HOLD, RECORD, CONTACTS),
            endStyle = EndButtonStyle.CIRCLE,
            bgTopHex = "#0B2B26", bgBottomHex = "#0F3D33",
            fgHex = "#FFFFFF", subHex = "#99F6E4",
            accentHex = "#22C55E", declineHex = "#EF4444", brandHex = "#2DD4BF",
            nameSizeSp = 26f,
            note = "Stock Sense: drag up/down + message to middle; in-call Mute/Keypad/Speaker, Hold/Record/Contacts (HTC support)."
        )
    )

    fun byId(id: String): CallScreenDesign =
        ALL.firstOrNull { it.id == id } ?: ALL.first { it.id == "vivo" }

    /** Old preset names (pre-v1.1.7) map to the matching new design id. */
    fun idForOldPreset(presetName: String): String = when (presetName) {
        "Vivo" -> "vivo"
        "OPPO" -> "oppo"
        "Motorola" -> "motorola"
        "Samsung" -> "samsung"
        "Google Pixel" -> "google"
        "Minimal Modern" -> "nothing"
        "Classic" -> "motorola"
        else -> "vivo"
    }
}
