package app.netlify.ringiva.sip

/**
 * Pure call-engine decisions (FIX 1.1.25, full-audit round), kept
 * Android-free so they are unit-testable on the JVM. Each policy is
 * the single place its decision is made; the Android/PJSIP code only
 * executes the outcome.
 */

/**
 * R-04: Ringiva has exactly one call UI (no call-waiting swap), so a
 * second call must never orphan the first. While any session is live
 * (active or ringing), a new incoming call is answered 486 Busy Here
 * and recorded as missed, and a new outgoing call is refused.
 */
object CallBusyPolicy {

    /** True when a session other than [newCallId] is live. */
    fun shouldBusyRejectIncoming(
        activeCallId: String?,
        incomingCallId: String?,
        newCallId: String
    ): Boolean =
        (activeCallId != null && activeCallId != newCallId) ||
            (incomingCallId != null && incomingCallId != newCallId)

    /** True when no session is live, so an outgoing call may start. */
    fun canStartOutgoing(activeCallId: String?, incomingCallId: String?): Boolean =
        activeCallId == null && incomingCallId == null
}

/**
 * Phantom-ring guard (v1.1.28): an incoming call may start alerting
 * only while the exact delegate that received the INVITE is still
 * current, no disconnect has been observed for it, and PJSIP still
 * reports the invite as incoming/early. The setup path is async and
 * can spend time resolving the caller or checking blocked numbers;
 * a caller who hangs up during that window must become a Missed
 * record, never a ringtone, notification or full-screen call.
 */
object IncomingCallLivenessPolicy {

    fun canStartRinging(
        isCurrentDelegate: Boolean,
        disconnectObserved: Boolean,
        inviteStateName: String?
    ): Boolean =
        isCurrentDelegate && !disconnectObserved &&
            (inviteStateName == "PJSIP_INV_STATE_INCOMING" ||
                inviteStateName == "PJSIP_INV_STATE_EARLY")

    /** A service start may alert only for the exact session that is
     *  still published and alive; a delayed start for a call that
     *  already ended must not post a stale notification/full-screen. */
    fun canAlertFromService(
        requestedCallId: String?,
        currentIncomingCallId: String?,
        isAlive: Boolean
    ): Boolean =
        requestedCallId != null &&
            requestedCallId == currentIncomingCallId &&
            isAlive

    /** Disconnect handling may clear/record only its own session. */
    fun isSessionForDisconnect(
        disconnectedCallId: String,
        sessionCallId: String?
    ): Boolean = sessionCallId != null && disconnectedCallId == sessionCallId
}

/** M-21: DTMF digits are exactly 0-9, * and #. Anything else (letters,
 *  SIP URI fragments, control chars) must never reach dialDtmf/INFO. */
object DtmfPolicy {
    fun isValidDigit(digit: Char): Boolean =
        digit in '0'..'9' || digit == '*' || digit == '#'
}

/**
 * M-21: DTMF digits keyed before the media is ACTIVE, tagged with the
 * call they belong to. Digits buffered for one call can never flush
 * into the next: [snapshot]/[removeFirst] only serve the owning call,
 * and [clear] drops them when that call ends.
 */
class DtmfBuffer {
    private var ownerCallId: Int? = null
    private val digits = mutableListOf<Char>()

    /** Buffer [digit] for [callId]. False when the digit is invalid.
     *  A different call taking over the buffer discards the old
     *  call's digits (they must not leak into the new call). */
    @Synchronized
    fun offer(callId: Int, digit: Char): Boolean {
        if (!DtmfPolicy.isValidDigit(digit)) return false
        if (ownerCallId != callId) {
            digits.clear()
            ownerCallId = callId
        }
        digits.add(digit)
        return true
    }

    /** Buffered digits for [callId] in keyed order (empty for any
     *  other call). */
    @Synchronized
    fun snapshot(callId: Int): List<Char> =
        if (ownerCallId == callId) digits.toList() else emptyList()

    /** Remove the head digit after a successful send. Only the owning
     *  call may consume, and only its own head digit. */
    @Synchronized
    fun removeFirst(callId: Int, digit: Char): Boolean {
        if (ownerCallId != callId || digits.firstOrNull() != digit) return false
        digits.removeAt(0)
        if (digits.isEmpty()) ownerCallId = null
        return true
    }

    /** Drop buffered digits: all of them when [callId] is null, else
     *  only that call's. */
    @Synchronized
    fun clear(callId: Int? = null) {
        if (callId == null || ownerCallId == callId) {
            digits.clear()
            ownerCallId = null
        }
    }

    @Synchronized
    fun isEmpty(): Boolean = digits.isEmpty()
}

/** How a DND-silenced incoming call may alert (M-11). */
enum class DndRingAction {
    RING_WITH_VIBRATION,
    RING_NO_VIBRATION,
    VIBRATION_ONLY,
    SILENT
}

/**
 * M-11: the DND ring decision. The defect: DND not silencing the
 * ringtone + the user's chosen ringtone being Silent (null URI) fell
 * into the default-tone branch and rang a tone the user never picked.
 * A null URI now means vibration-only (or silent), never the default
 * ringtone.
 */
object DndRingPolicy {
    fun decide(
        silenceRingtone: Boolean,
        silenceVibration: Boolean,
        hasRingtoneUri: Boolean
    ): DndRingAction = when {
        !silenceRingtone && hasRingtoneUri ->
            if (silenceVibration) DndRingAction.RING_NO_VIBRATION
            else DndRingAction.RING_WITH_VIBRATION
        // Ringtone silenced by DND, or the user chose Silent: no tone
        // may play. Vibration only when DND allows it.
        !silenceVibration -> DndRingAction.VIBRATION_ONLY
        else -> DndRingAction.SILENT
    }
}

/**
 * R-03: the microphone must not feed the recorder while the user is
 * muted or the call is on hold — speech believed private must never
 * reach the WAV file.
 */
object RecordingGatePolicy {
    fun feedCapture(isMuted: Boolean, isOnHold: Boolean): Boolean =
        !isMuted && !isOnHold
}

/**
 * M-20: reconcile the session hold flag from the real media state
 * instead of trusting the optimistic tap. [mediaStatus] is the
 * pjsua_call_media_status name. Returns the reconciled local-hold
 * value, or null when the media state says nothing about local hold
 * (REMOTE_HOLD is the other side holding us; NONE/ERROR unknown).
 */
object HoldReconcilePolicy {
    fun reconciledHold(mediaStatus: String?, currentHold: Boolean): Boolean? =
        when (mediaStatus) {
            "PJSUA_CALL_MEDIA_LOCAL_HOLD" -> true
            "PJSUA_CALL_MEDIA_ACTIVE" -> false
            "PJSUA_CALL_MEDIA_REMOTE_HOLD" -> currentHold
            else -> null
        }
}

/** A validated TURN server endpoint (M-18). [transport] is one of
 *  "udp", "tcp", "tls" (lowercase). */
data class TurnEndpoint(val host: String, val port: Int, val transport: String)

/**
 * M-18: parse/validate the stored TURN server value. Accepts
 * `host`, `host:port`, `turn:host:port`, `turns:host:port` and an
 * optional `?transport=udp|tcp|tls`. Default ports: 3478, or 5349
 * for TLS. Returns null for anything unusable (blank, whitespace,
 * bad port, unknown transport) so the caller can disable TURN
 * honestly instead of handing PJSIP a broken string.
 */
object TurnServerPolicy {
    fun parse(raw: String): TurnEndpoint? {
        var rest = raw.trim()
        if (rest.isEmpty() || rest.any { it.isWhitespace() }) return null
        var transport: String? = null
        when {
            rest.startsWith("turns:", ignoreCase = true) -> {
                transport = "tls"
                rest = rest.substring(6)
            }
            rest.startsWith("turn:", ignoreCase = true) -> rest = rest.substring(5)
        }
        val query = rest.substringAfter("?", "")
        rest = rest.substringBefore("?")
        if (query.isNotEmpty()) {
            val param = query.split("&").firstOrNull {
                it.startsWith("transport=", ignoreCase = true)
            } ?: return null
            transport = param.substringAfter("=").lowercase()
        }
        if (transport != null && transport !in setOf("udp", "tcp", "tls")) return null
        val effectiveTransport = transport ?: "udp"

        val host: String
        val port: Int
        if (rest.startsWith("[")) {
            val close = rest.indexOf(']')
            if (close <= 1) return null
            host = rest.substring(1, close)
            val tail = rest.substring(close + 1)
            port = when {
                tail.isEmpty() -> defaultPort(effectiveTransport)
                tail.startsWith(":") -> tail.substring(1).toIntOrNull() ?: return null
                else -> return null
            }
        } else {
            val parts = rest.split(":")
            when (parts.size) {
                1 -> {
                    host = parts[0]
                    port = defaultPort(effectiveTransport)
                }
                2 -> {
                    host = parts[0]
                    port = parts[1].toIntOrNull() ?: return null
                }
                else -> return null
            }
        }
        if (host.isBlank() || host.contains("/") || host.contains("@")) return null
        if (port !in 1..65535) return null
        return TurnEndpoint(host, port, effectiveTransport)
    }

    private fun defaultPort(transport: String): Int =
        if (transport == "tls") 5349 else 3478
}

/** One loaded account as the outgoing-choice policy sees it (M-22). */
data class OutgoingAccountChoice(
    val id: Long,
    val isDefault: Boolean,
    val isEnabled: Boolean
)

/**
 * M-22: which account an outgoing call leaves on. An explicit choice
 * wins; otherwise the default account (enabled first), never an
 * arbitrary ConcurrentHashMap-first entry — the Telecom path passes
 * no account, so this fallback IS the system-dialer behaviour.
 */
object OutgoingAccountPolicy {
    fun chooseId(explicitId: Long?, choices: List<OutgoingAccountChoice>): Long? {
        if (explicitId != null) return explicitId
        return choices.firstOrNull { it.isDefault && it.isEnabled }?.id
            ?: choices.firstOrNull { it.isDefault }?.id
            ?: choices.firstOrNull { it.isEnabled }?.id
            ?: choices.firstOrNull()?.id
    }
}

/** What to do when audio focus changes mid-call (m-11). */
enum class AudioFocusAction {
    NONE,

    /** Put the SIP call on hold: another call/app owns audio now. */
    HOLD_CALL
}

/**
 * m-11: audio-focus loss handling. Permanent and transient loss
 * (a competing GSM/VoIP call, another voice app) hold the SIP call
 * instead of two audios fighting; duck requests are ignored (voice
 * communication does not duck); gain never auto-unholds — the user
 * resumes explicitly. Values are the AudioManager AUDIOFOCUS_*
 * constants, spelled out so this stays Android-free:
 * LOSS=-1, LOSS_TRANSIENT=-2, LOSS_TRANSIENT_CAN_DUCK=-3, GAIN=1.
 */
object AudioFocusPolicy {
    fun decide(focusChange: Int, hasActiveCall: Boolean, isOnHold: Boolean): AudioFocusAction {
        if (!hasActiveCall || isOnHold) return AudioFocusAction.NONE
        return when (focusChange) {
            -1, -2 -> AudioFocusAction.HOLD_CALL
            else -> AudioFocusAction.NONE
        }
    }
}
