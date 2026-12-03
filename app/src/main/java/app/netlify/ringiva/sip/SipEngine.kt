package app.netlify.ringiva.sip

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.telecom.DisconnectCause
import android.util.Log
import app.netlify.ringiva.BuildConfig
import app.netlify.ringiva.DeveloperConfig
import app.netlify.ringiva.data.RingivaDatabase
import app.netlify.ringiva.data.entity.CallRecordEntity
import app.netlify.ringiva.data.entity.SipAccountEntity
import app.netlify.ringiva.data.security.KeystoreHelper
import app.netlify.ringiva.service.VoipConnectionService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.pjsip.pjsua2.*
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class TestRegistrationReport(
    val success: Boolean,
    val statusCode: Int,
    val reasonPhrase: String,
    val rttMs: Long,
    val resolvedIp: String,
    val serverBanner: String,
    val transport: String,
    val errorMessage: String? = null,
    // FIX (1.1.17): the registrar URI the attempt actually registered to
    // (single resolver — see SipRegistrar). Shown in the test dialog so a
    // stale/wrong host is visible without logcat.
    val registrarUri: String = ""
)

object SipEngine {

    private const val TAG = "RingivaSipEngine"

    /**
     * PJSIP software echo-canceller tail, in milliseconds. 200 is the pjsua
     * default. 0 disables echo cancellation entirely (the previous value —
     * the cause of the reported echo). The canceller is the Speex AEC: the
     * only software EC compiled into libpjsua2.so (no WebRTC AEC in this
     * build, verified from the .so's strings).
     */
    const val EC_TAIL_MS = 200L

    /** Tail length last applied via AudDevManager.setEcOptions, or null if
     *  never applied in this process. Used so applyEchoCancellation only
     *  re-applies when the desired state changes — setEcOptions restarts
     *  the sound device, so it must never be called repeatedly. Reset to
     *  null when a call disconnects so the next call re-applies once. */
    @Volatile
    private var lastAppliedEcTailMs: Long? = null

    private var pjsipThread: HandlerThread? = null
    private var pjsipHandler: Handler? = null
    internal val pjsipLock = Any()
    private val initLock = Any()

    @Volatile
    internal var endpoint: Endpoint? = null
    private var isLibraryLoaded = false
    private var isInitialized = false

    lateinit var appContext: Context
        private set
    lateinit var audioManager: AudioManager
        internal set
    var audioRouter: SipAudioRouter? = null
        internal set

    internal val accountMap = ConcurrentHashMap<Long, SipAccountDelegate>()
    internal val accountConfigs = ConcurrentHashMap<Long, SipAccountEntity>()
    internal val callMap = ConcurrentHashMap<Int, SipCallDelegate>()
    private val transportManager = SipTransportManager()
    private val registeredThreads = java.util.Collections.synchronizedSet(mutableSetOf<Long>())

    private val _activeCall = MutableStateFlow<ActiveCallSession?>(null)
    val activeCall: StateFlow<ActiveCallSession?> = _activeCall.asStateFlow()

    private val _incomingCall = MutableStateFlow<ActiveCallSession?>(null)
    val incomingCall: StateFlow<ActiveCallSession?> = _incomingCall.asStateFlow()

    private val _accountStatuses = MutableStateFlow<Map<Long, String>>(emptyMap())
    val accountStatuses: StateFlow<Map<Long, String>> = _accountStatuses.asStateFlow()

    /**
     * Per-account registration attempt epochs (FIX 1.1.17). `testRegistration`
     * used to read the pre-existing `accountStatuses` map entry — which
     * belonged to the OLD delegate it had just deleted — and exited in ~20 ms
     * reporting the STALE failure as the current test's result ("Handshake
     * RTT 20 ms"). Each `addAccount` that creates a new delegate now bumps
     * the epoch and records an initial "Registering" event; `onRegState`
     * stamps its event with the current epoch; the test waits for an event
     * carrying the epoch of ITS attempt only.
     */
    // NB: internal (not private) because the internal regEventFor()
    // exposes it as its return type.
    internal data class RegEvent(val epoch: Int, val status: String, val code: Int, val atMs: Long)
    private val regEpoch = ConcurrentHashMap<Long, Int>()
    private val regEvents = ConcurrentHashMap<Long, RegEvent>()

    /** Called by SipAccountDelegate.onRegState after setAccountStatus. */
    internal fun recordRegEvent(accountId: Long, status: String, code: Int) {
        val epoch = regEpoch[accountId] ?: 0
        regEvents[accountId] = RegEvent(epoch, status, code, System.currentTimeMillis())
    }

    internal fun currentRegEpoch(accountId: Long): Int = regEpoch[accountId] ?: 0

    internal fun regEventFor(accountId: Long, epoch: Int): RegEvent? {
        val event = regEvents[accountId]
        return if (event != null && event.epoch == epoch) event else null
    }

    @Volatile
    var lastCallError: String? = null
        internal set

    private val engineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var durationJob: Job? = null
    private var wakeLockManager: SipWakeLockManager? = null
    @Volatile
    private var lastActiveSessionForHistory: ActiveCallSession? = null
    private val recordedCallHistoryKeys = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    fun acquireIncomingWakeLock() {
        try {
            wakeLockManager?.acquireIncomingWakeLock(60_000L)
        } catch (_: Throwable) {}
    }

    fun releaseIncomingWakeLock() {
        try {
            wakeLockManager?.releaseIncomingWakeLock()
        } catch (_: Throwable) {}
    }

    // For backwards compatibility with calls to SipEngine.getInstance(context)
    fun getInstance(context: Context): SipEngine {
        if (!::appContext.isInitialized) {
            init(context.applicationContext)
        }
        return this
    }

    internal fun runOnPjsipThread(block: () -> Unit) {
        val h = pjsipHandler
        if (h != null) {
            h.post(block)
        } else {
            try { block() } catch (e: Throwable) {
                SipLogger.log(TAG, "runOnPjsipThread (no thread): ${e.message}", true)
            }
        }
    }

    internal fun <T> runOnPjsipThreadAndWait(block: () -> T): T? {
        val h = pjsipHandler ?: return try { block() } catch (e: Throwable) {
            SipLogger.log(TAG, "runOnPjsipThreadAndWait error: ${e.message}", true)
            null
        }
        if (Thread.currentThread() === pjsipThread) {
            return try { block() } catch (e: Throwable) { null }
        }
        val latch = java.util.concurrent.CountDownLatch(1)
        var result: T? = null
        h.post {
            try {
                result = block()
            } catch (e: Throwable) {
                SipLogger.log(TAG, "runOnPjsipThreadAndWait block error: ${e.message}", true)
            } finally {
                latch.countDown()
            }
        }
        try {
            latch.await(10, java.util.concurrent.TimeUnit.SECONDS)
        } catch (_: InterruptedException) {}
        return result
    }

    private fun ensurePjsipThread() {
        if (pjsipThread != null && pjsipThread?.isAlive == true && pjsipHandler != null) return
        val t = HandlerThread("RingivaPjsipThread").apply { start() }
        pjsipThread = t
        pjsipHandler = Handler(t.looper)
        pjsipHandler?.post {
            registerCurrentThreadEx()
            SipLogger.log(TAG, "PJSIP worker thread ready: ${Thread.currentThread().name}")
        }
    }

    internal fun registerCurrentThreadEx() {
        val ep = endpoint ?: run {
            SipLogger.log(TAG, "[PJSIP-THREAD] registerCurrentThreadEx skipped: Endpoint is null", false)
            return
        }
        val currentThread = Thread.currentThread()
        try {
            val isRegistered = try { ep.libIsThreadRegistered() } catch (t: Throwable) { false }
            if (isRegistered) {
                return
            }
            val threadName = currentThread.name.take(16).ifBlank { "PjsipCaller" }
            ep.libRegisterThread(threadName)
            SipLogger.log(TAG, "[PJSIP-THREAD] Successfully registered thread '$threadName' (id=${currentThread.id}) in native pjlib")
        } catch (e: Throwable) {
            val msg = e.message ?: ""
            if (msg.contains("already registered", ignoreCase = true)) {
                // Harmless native notification
            } else {
                SipLogger.log(TAG, "[PJSIP-THREAD] Thread registration failed for '${currentThread.name}': $msg", true)
            }
        }
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioRouter = SipAudioRouter(appContext, audioManager)
        try {
            wakeLockManager = SipWakeLockManager(appContext)
        } catch (_: Throwable) {}

        if (endpoint != null || isInitialized) return

        ensurePjsipThread()
        pjsipHandler?.post {
            doInitLocked(appContext)
        }
    }

    private fun doInitLocked(context: Context) {
        registerCurrentThreadEx()
        synchronized(initLock) {
            if (endpoint != null) return

            try {
                if (!isLibraryLoaded) {
                    try {
                        System.loadLibrary("pjsua2")
                        isLibraryLoaded = true
                        SipLogger.log(TAG, "Native library pjsua2 loaded successfully")
                    } catch (e: Throwable) {
                        SipLogger.log(TAG, "Failed to load native pjsua2: ${e.message}", true)
                    }
                }

                if (!isLibraryLoaded) {
                    SipLogger.log(TAG, "PJSIP native library is not loaded; operating in safe mode", true)
                    return
                }

                val ep = Endpoint()
                ep.libCreate()

                val epCfg = EpConfig().apply {
                    logConfig.level = 4
                    logConfig.consoleLevel = 4

                    medConfig.apply {
                        clockRate = 16000
                        sndClockRate = 48000
                        // Echo cancellation: PJSIP software EC (Speex AEC —
                        // the only software EC compiled into libpjsua2.so;
                        // WebRTC AEC is not in this build). ecTailLen is the
                        // tail in milliseconds; 0 DISABLES echo cancellation
                        // entirely. It was 0, so the remote party heard
                        // their own voice repeated back (worst on
                        // loudspeaker). 200 ms is the pjsua default tail.
                        // DialDuo ships the same 0 (relying on device HAL
                        // AEC, which does not apply on this user's Vivo) —
                        // do not copy that fault. ecOptions 0 =
                        // PJMEDIA_ECHO_DEFAULT.
                        ecOptions = 0
                        ecTailLen = EC_TAIL_MS
                        noVad = true
                        quality = 7
                        channelCount = 1
                        audioFramePtime = 20
                        jbInit = 60
                        jbMinPre = 60
                        jbMax = 400
                    }

                    uaConfig.apply {
                        // Real app version from the build (was a hardcoded "Ringiva/2.0").
                        userAgent = "Ringiva/${BuildConfig.VERSION_NAME} (Android; Kotlin)"
                        maxCalls = 4
                        try {
                            stunServer.add("stun.l.google.com:19302")
                            stunServer.add("stun.cloudflare.com:3478")
                        } catch (_: Throwable) {}
                    }
                }

                ep.libInit(epCfg)
                ep.libStart()

                // Configure standard audio device defaults
                try {
                    val adm = ep.audDevManager()
                    adm.setCaptureDev(-1)
                    adm.setPlaybackDev(-1)
                } catch (_: Throwable) {}

                endpoint = ep
                isInitialized = true
                SipLogger.log(TAG, "Ringiva PJSIP Endpoint started successfully")

                // FIX (1.1.15, hardening): register the main thread with
                // pjlib now that an endpoint exists, so any future pjsua2
                // call from the main thread no longer trips the pjlib
                // thread-registration assertion. This is hardening only —
                // the recorder calls are routed through the PJSIP thread.
                Handler(Looper.getMainLooper()).post { registerCurrentThreadEx() }

                // Apply the persisted codec enable/disable state to the engine
                // (codecs the engine does not report get no toggle).
                try {
                    applyCodecPriorities()
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "Applying codec priorities after init failed: ${e.message}", true)
                }

                // Auto-register any active enabled accounts from Room database
                engineScope.launch {
                    loadAndRegisterDatabaseAccounts()
                }

            } catch (e: Throwable) {
                SipLogger.log(TAG, "PJSIP Endpoint initialization failed: ${e.message}", true)
            }
        }
    }

    /**
     * FIX (1.1.17): boot validation. A stored row that cannot be registered
     * (no registrar host, no username, or an undecryptable stored password)
     * is NOT silently registered to a wrong host — it is marked
     * "Needs Attention" with the reason, so the user sees what to fix
     * instead of a bare timeout. Valid rows are normalised first (blank
     * server filled from the domain, port repaired) and the normalised row
     * is persisted back only when it changed.
     */
    private suspend fun loadAndRegisterDatabaseAccounts() {
        try {
            val db = RingivaDatabase.getInstance(appContext)
            val accounts = db.sipAccountDao().getEnabledAccounts()
            for (raw in accounts) {
                val acc = SipRegistrar.normalised(raw)
                if (acc != raw) {
                    try {
                        db.sipAccountDao().updateAccount(acc)
                    } catch (_: Throwable) {}
                }
                val problem = SipRegistrar.validationProblem(acc)
                    ?: if (acc.passwordEncrypted.isNotBlank() &&
                        KeystoreHelper.decryptResult(acc.passwordEncrypted).isFailure
                    ) {
                        "Stored password unreadable — please re-enter it."
                    } else null
                if (problem != null) {
                    SipLogger.log(TAG, "Account ${acc.id} needs attention: $problem", true)
                    setAccountStatus(acc.id, "Needs Attention")
                    try {
                        db.sipAccountDao().updateRegistrationStatus(
                            acc.id, "Needs Attention", problem, 0, System.currentTimeMillis()
                        )
                    } catch (_: Throwable) {}
                    continue
                }
                // FIX (1.1.19): honest badge across restarts. Until this
                // account's delegate reports its real outcome, the badge
                // must not show a stale "Registered" left in the DB by a
                // previous process. onRegState overwrites this as soon as
                // the fresh REGISTER is answered.
                setAccountStatus(acc.id, "Registering")
                try {
                    db.sipAccountDao().updateRegistrationStatus(
                        acc.id, "Registering", "", 0, System.currentTimeMillis()
                    )
                } catch (_: Throwable) {}
                addAccount(acc)
            }
        } catch (e: Exception) {
            SipLogger.log(TAG, "Failed to load database accounts: ${e.message}", true)
        }
    }

    fun addAccount(account: SipAccountEntity, overridePassword: String? = null): Boolean {
        SipLogger.log(TAG, "addAccount: id=${account.id} user=${account.sipUsername} registrar=${SipRegistrar.registrarUri(account)}")
        return runOnPjsipThreadAndWait {
            addAccountOnPjsipThread(account, overridePassword)
        } ?: false
    }

    private fun addAccountOnPjsipThread(account: SipAccountEntity, overridePassword: String? = null): Boolean {
        registerCurrentThreadEx()
        val ep = endpoint ?: run {
            SipLogger.log(TAG, "addAccount failed: endpoint is null", true)
            lastCallError = "PJSIP engine is not initialized."
            return false
        }

        // FIX (1.1.17): normalise the row in memory first, so every field
        // below (host, port, proxy) comes from one consistent state.
        val acc = SipRegistrar.normalised(account)

        // FIX (1.1.17): validate the stored password BEFORE deleting the old
        // delegate. Before this fix the check ran after the delete, so a
        // keystore failure stranded the account: the last-good delegate was
        // already gone and PJSIP's own 30 s retry died with it.
        val password: String = if (!overridePassword.isNullOrBlank()) {
            overridePassword
        } else {
            val result = KeystoreHelper.decryptResult(acc.passwordEncrypted)
            if (result.isFailure) {
                val msg = "Stored password unreadable — please re-enter it."
                lastCallError = msg
                SipLogger.log(TAG, "addAccount ${acc.id}: stored password could not be decrypted; keeping last-good delegate", true)
                setAccountStatus(acc.id, "Password Unreadable")
                engineScope.launch {
                    try {
                        RingivaDatabase.getInstance(appContext).sipAccountDao()
                            .updateRegistrationStatus(acc.id, "Password Unreadable", msg, 0, System.currentTimeMillis())
                    } catch (_: Throwable) {}
                }
                return false
            }
            result.getOrDefault("")
        }

        try {
            // Remove previous instance if existing (only now that the new
            // config is proven usable — password decrypted above).
            accountMap[acc.id]?.let { oldDelegate ->
                try { oldDelegate.delete() } catch (_: Throwable) {}
                accountMap.remove(acc.id)
            }

            val cleanUsername = acc.sipUsername.trim()
            // FIX (1.1.17): ONE resolver for the registrar host (SipRegistrar).
            // The old code registered to sipDomain-first here while
            // testRegistration resolved sipServer-first, so a drifted row
            // sent REGISTER to a stale host while the test showed the other.
            val cleanDomain = SipRegistrar.resolveRegistrarHost(acc)
            val registrarUri = SipRegistrar.registrarUri(acc)
            if (acc.sipDomain.isNotBlank() && acc.sipServer.isNotBlank() &&
                SipRegistrar.cleanHost(acc.sipDomain) != SipRegistrar.cleanHost(acc.sipServer)
            ) {
                SipLogger.log(
                    TAG,
                    "addAccount ${acc.id}: sipDomain '${acc.sipDomain}' differs from sipServer '${acc.sipServer}'; registering to sipServer ($registrarUri)",
                    true
                )
            }
            val cleanProxy = acc.outboundProxy.trim().removePrefix("sip:").removePrefix("sips:")

            val acfg = AccountConfig().apply {
                idUri = "sip:$cleanUsername@$cleanDomain"

                val transportSuffix = when (acc.transport.uppercase()) {
                    "TCP" -> ";transport=tcp"
                    "TLS" -> ";transport=tls"
                    else -> ""
                }

                regConfig.registrarUri = registrarUri

                regConfig.timeoutSec = 180
                regConfig.retryIntervalSec = 30
                regConfig.firstRetryIntervalSec = 15
                regConfig.delayBeforeRefreshSec = 90

                try {
                    // FIX (1.1.17, DialDuo parity): do NOT use STUN for SIP
                    // signalling. PJSIP's default resolves the account's
                    // public (CGNAT) address via STUN and puts it in Via /
                    // Contact; a private 10.x SBC may then fail to route
                    // the 401 back. Rely on Via received/rport +
                    // contactRewrite instead, exactly as DialDuo does.
                    natConfig.sipStunUse = pjsua_stun_use.PJSUA_STUN_USE_DISABLED
                    natConfig.sipOutboundUse = 0
                    natConfig.udpKaIntervalSec = 15L
                    natConfig.contactRewriteUse = 1
                    natConfig.contactUseSrcPort = 1
                    natConfig.viaRewriteUse = 1
                    natConfig.sdpNatRewriteUse = 1
                } catch (_: Throwable) {}

                val authUser = acc.authUsername.ifBlank { cleanUsername }
                val cred = AuthCredInfo("digest", "*", authUser, 0, password)
                sipConfig.authCreds.add(cred)

                if (cleanProxy.isNotBlank()) {
                    val proxyUri = if (cleanProxy.contains(";lr")) {
                        "sip:$cleanProxy"
                    } else {
                        "sip:$cleanProxy$transportSuffix;lr"
                    }
                    sipConfig.proxies.add(proxyUri)
                }

                transportManager.createTransport(ep, acc.transport) { msg, isErr ->
                    SipLogger.log(TAG, msg, isErr)
                }
                // FIX (1.1.17, DialDuo parity): pin the account to the
                // transport just created, instead of letting PJSIP pick
                // one (wrong pick = REGISTER out over TCP/TLS to a
                // UDP-only server, i.e. no response at all).
                val tpId = transportManager.transportIdFor(acc.transport)
                if (tpId >= 0) sipConfig.transportId = tpId
            }

            val delegate = SipAccountDelegate(
                accountId = acc.id,
                accountEntity = acc,
                appContext = appContext,
                callMap = callMap
            ) { msg, isErr ->
                SipLogger.log(TAG, msg, isErr)
            }

            // FIX (1.1.17): bump the registration epoch BEFORE creating the
            // delegate, so any onRegState — even a fast one during create —
            // is stamped with THIS attempt's epoch and testRegistration waits
            // for it instead of a stale status from the old delegate.
            val newEpoch = (regEpoch[acc.id] ?: 0) + 1
            regEpoch[acc.id] = newEpoch
            regEvents[acc.id] = RegEvent(newEpoch, "Registering", 0, System.currentTimeMillis())

            delegate.create(acfg)
            accountMap[acc.id] = delegate
            accountConfigs[acc.id] = acc

            SipLogger.log(TAG, "Account ${acc.id} added and registering to ${acfg.regConfig.registrarUri}" +
                if (cleanProxy.isNotBlank()) " via outbound proxy sip:$cleanProxy" else "")
            return true
        } catch (e: Throwable) {
            SipLogger.log(TAG, "Failed to create account ${acc.id}: ${e.message}", true)
            return false
        }
    }

    fun removeAccount(accountId: Long) {
        runOnPjsipThread {
            registerCurrentThreadEx()
            accountMap[accountId]?.let { delegate ->
                try {
                    delegate.delete()
                    SipLogger.log(TAG, "Account $accountId removed from PJSIP")
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "Error removing account $accountId: ${e.message}", true)
                }
                accountMap.remove(accountId)
                accountConfigs.remove(accountId)
            }
        }
    }

    fun reRegisterAllAccounts() {
        runOnPjsipThread {
            registerCurrentThreadEx()
            accountMap.forEach { (id, delegate) ->
                try {
                    delegate.setRegistration(true)
                    SipLogger.log(TAG, "Re-registration requested for account $id")
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "Re-registration failed for account $id: ${e.message}", true)
                }
            }
        }
    }

    /**
     * Last onRegState event time (ms) for an account, or null when no
     * registration event has been seen in this process. Read by the
     * foreground refresh so a stale registration can be detected
     * without trusting the DB badge.
     */
    internal fun lastRegEventMs(accountId: Long): Long? = regEvents[accountId]?.atMs

    /** Last onRegState status for an account, or null when unseen. */
    internal fun lastRegStatus(accountId: Long): String? = regEvents[accountId]?.status

    /**
     * FIX (1.1.22): re-register SIP on every foreground when the
     * registration is stale. Called from MainActivity.onResume().
     *
     * The diagnosis (ringiva-v1121-DOZE-DIAGNOSIS.md) proved why
     * opening the app did not fix dead incoming calls: onResume
     * re-registered only the Telecom account, SipEngine.init()
     * early-returns when the endpoint exists, and
     * reRegisterAllAccounts() had no caller on foreground — while the
     * DB badge kept saying "Registered" from a previous process.
     * Only an outgoing call repaired the path (its outbound UDP
     * INVITE re-created the NAT binding).
     *
     * This is the repair trigger that was missing: for every loaded
     * (enabled — "Stay registered" ON) account whose last onRegState
     * is stale per RegistrationHealthPolicy (or never happened in
     * this process), force a re-REGISTER. The badge is first written
     * "Registering" — in memory and in the DB — so it never shows a
     * stale "Registered" while the fresh REGISTER is unanswered;
     * onRegState overwrites it with the real outcome as soon as the
     * server answers. Accounts with a fresh event, or with a
     * REGISTER already in flight, are left alone (PJSIP's own 90 s
     * refresh is running for them). No-op when the engine has no
     * accounts loaded. Safe to call on any thread; runs on the
     * PJSIP thread.
     */
    fun refreshRegistrationOnForeground() {
        runOnPjsipThread {
            registerCurrentThreadEx()
            val now = System.currentTimeMillis()
            accountMap.forEach { (id, delegate) ->
                val event = regEvents[id]
                if (!app.netlify.ringiva.service.RegistrationHealthPolicy
                        .shouldReRegisterOnForeground(event?.atMs, event?.status, now)
                ) {
                    return@forEach
                }
                // Honest badge first: never keep showing a stale
                // "Registered" while the fresh REGISTER is unanswered.
                setAccountStatus(id, "Registering")
                engineScope.launch {
                    try {
                        RingivaDatabase.getInstance(appContext).sipAccountDao()
                            .updateRegistrationStatus(id, "Registering", "", 0, now)
                    } catch (_: Throwable) {}
                }
                try {
                    delegate.setRegistration(true)
                    SipLogger.log(TAG, "Foreground refresh: re-registration requested for account $id (last event ${event?.status} @ ${event?.atMs})")
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "Foreground refresh failed for account $id: ${e.message}", true)
                }
            }
        }
    }

    /**
     * Full engine rebuild after a network-interface switch (Wi-Fi <->
     * cellular). A bare re-REGISTER is not enough: the transports stay
     * bound to the old interface/IP, so registration can die after a
     * switch. Ported from DialDuo's reconnectOnNetworkChange, adapted to
     * Ringiva's types. Removes all accounts, closes + recreates the
     * transports, re-adds all accounts. Optionally binds the process to
     * the new network while doing it (like DialDuo) so the new REGISTER
     * goes out on the new interface.
     *
     * If a call is active, the full rebuild is NOT done — tearing down
     * accounts under a live call is worse than the switch itself. The
     * lighter handleIpChange (re-register + media repair) runs instead.
     * Runs on the PJSIP thread.
     */
    fun reconnectOnNetworkChange(network: Network? = null) {
        runOnPjsipThread {
            registerCurrentThreadEx()
            if (_activeCall.value != null) {
                SipLogger.log(TAG, "reconnectOnNetworkChange: call active, using handleIpChange instead of full rebuild", false)
                handleIpChangeLocked()
                return@runOnPjsipThread
            }
            val ep = endpoint ?: return@runOnPjsipThread
            SipLogger.log(TAG, "reconnectOnNetworkChange: rebuilding engine for new network", false)
            val savedConfigs = accountConfigs.values.toList()
            // Remove all accounts first — their transports are bound to
            // the old interface. accountConfigs is kept: re-add reads it.
            accountMap.keys.toList().forEach { accId ->
                try {
                    accountMap[accId]?.delete()
                } catch (_: Throwable) {}
                accountMap.remove(accId)
            }
            val cm = try {
                appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            } catch (_: Throwable) {
                null
            }
            val boundToNetwork = if (network != null &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && cm != null
            ) {
                try {
                    cm.bindProcessToNetwork(network)
                    SipLogger.log(TAG, "Bound process to network: $network", false)
                    true
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "bindProcessToNetwork failed: ${e.message}", true)
                    false
                }
            } else false
            try {
                transportManager.closeTransports(ep) { msg, isErr -> SipLogger.log(TAG, msg, isErr) }
                transportManager.recreateTransports(ep) { msg, isErr -> SipLogger.log(TAG, msg, isErr) }
                savedConfigs.forEach { config ->
                    try {
                        addAccountOnPjsipThread(config)
                    } catch (e: Throwable) {
                        SipLogger.log(TAG, "Failed to re-add account ${config.id} after network change: ${e.message}", true)
                    }
                }
            } finally {
                if (boundToNetwork && cm != null) {
                    try {
                        cm.bindProcessToNetwork(null)
                    } catch (_: Throwable) {}
                }
            }
        }
    }

    /**
     * Local IP changed (e.g. Wi-Fi -> cellular). Re-registers all accounts
     * and re-establishes the media bridge for any in-progress call so a
     * switch doesn't leave audio one-way or silent. Ported from DialDuo's
     * handleIpChange (which notes pjsua 2.5 has no IpChangeParam API).
     * Does NOT remove accounts — safe to call mid-call.
     */
    fun handleIpChange() {
        runOnPjsipThread { handleIpChangeLocked() }
    }

    /** The actual IP-change repair. Must run on the PJSIP thread. */
    private fun handleIpChangeLocked() {
        registerCurrentThreadEx()
        if (endpoint == null) return
        try {
            SipLogger.log(TAG, "handleIpChange: re-registering accounts", false)
            accountMap.values.forEach { acc ->
                try {
                    acc.setRegistration(true)
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "handleIpChange: re-register failed: ${e.message}", true)
                }
            }
            // Re-establish media for any in-progress call.
            callMap.keys.toList().forEach { callId ->
                try {
                    // ORDER MATTERS (DialDuo): restarting the sound device
                    // tears down existing startTransmit bridges, so the
                    // device + EC must be forced FIRST, then the bridges
                    // re-established with fresh media objects.
                    forceAudioDevicesForCall()
                    applyEchoCancellation()
                    reconnectAudioPathForCall(callId)
                    SipLogger.log(TAG, "handleIpChange: reconnected audio for active callId=$callId", false)
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "handleIpChange: failed to reconnect audio for callId=$callId: ${e.message}", true)
                }
            }
        } catch (e: Throwable) {
            SipLogger.log(TAG, "handleIpChange failed: ${e.message}", true)
        }
    }

    /**
     * Restarts the PJSIP sound device with auto-selection. Re-applying
     * setCaptureDev/setPlaybackDev restarts the device even for the same
     * value (-1), which re-opens the mic and ensures the conference-bridge
     * startTransmit() calls operate against a live capture device.
     * Ported from DialDuo's forceAudioDevicesForCall. Must run on the
     * PJSIP thread.
     */
    private fun forceAudioDevicesForCall() {
        try {
            val adm = endpoint?.audDevManager() ?: return
            val devs = adm.enumDev()
            val names = (0 until devs.size.toInt()).map { i ->
                val info = try { devs.get(i) } catch (_: Throwable) { null }
                "${i}:${info?.name}"
            }.joinToString(", ")
            adm.setCaptureDev(-1)
            adm.setPlaybackDev(-1)
            SipLogger.log(TAG, "Call audio: restarted sound device (auto-select). Available: [$names]", false)
        } catch (e: Throwable) {
            SipLogger.log(TAG, "forceAudioDevicesForCall failed: ${e.message}", true)
        }
    }

    /**
     * Re-establishes the bidirectional audio path (device -> call, call ->
     * device) for an active call. Used after network switches and un-hold,
     * where pjsua does not always re-fire onCallMediaState with a usable
     * media state. Ported from DialDuo's reconnectAudioPathForCall, adapted
     * to Ringiva's session model (ActiveCallSession + RecordingManager).
     * Safe to call from any thread (posts to the PJSIP thread).
     */
    fun reconnectAudioPathForCall(callId: Int) {
        runOnPjsipThread {
            registerCurrentThreadEx()
            synchronized(pjsipLock) {
                try {
                    val call = callMap[callId] ?: return@runOnPjsipThread
                    val ci = call.info
                    val adm = endpoint?.audDevManager() ?: return@runOnPjsipThread
                    val captureMedia = adm.captureDevMedia
                    val playbackMedia = adm.playbackDevMedia
                    audioRouter?.requestAudioFocus()
                    for (i in 0 until ci.media.size.toInt()) {
                        val mi = ci.media.get(i)
                        if (mi.type != pjmedia_type.PJMEDIA_TYPE_AUDIO) continue
                        if (mi.status != pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE) continue
                        val aud = AudioMedia.typecastFromMedia(call.getMedia(mi.index.toLong()))
                        // Correct PJSIP directions: RX = call media ->
                        // playback (speaker); TX = capture (mic) -> call.
                        aud.startTransmit(playbackMedia)
                        captureMedia.startTransmit(aud)
                        // Re-apply TX gain so a previous mute state is
                        // respected (0 = muted, MIC_GAIN_REAL otherwise),
                        // and the RX (listening) level (DialDuo parity).
                        val session = _activeCall.value
                        aud.adjustTxLevel(if (session?.isMuted == true) 0f else SipAudioController.MIC_GAIN_REAL)
                        aud.adjustRxLevel(
                            SipAudioController.callVolumeToPjsipLevel(SipAudioController.DEFAULT_RX_VOLUME)
                        )
                        // Recording: bridge both directions into the
                        // recorder again if it is active.
                        if (RecordingManager.isRecordingActive()) {
                            RecordingManager.attachCallAudio(aud, captureMedia)
                        }
                        SipLogger.log(TAG, "reconnectAudioPathForCall: re-established audio path for callId=$callId stream=$i", false)
                    }
                    // Media is ACTIVE again — flush any DTMF keyed while
                    // the path was down.
                    SipAudioController.flushPendingDtmf()
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "reconnectAudioPathForCall failed for callId=$callId: ${e.message}", true)
                }
            }
        }
    }

    fun startOutgoingCall(
        targetNumberOrUri: String,
        targetName: String = "",
        account: SipAccountEntity? = null
    ): Boolean {
        val dest = targetNumberOrUri.trim()
        SipLogger.log(TAG, "[OUTGOING-CALL-FLOW][Step 1/6] startOutgoingCall invoked: dest='$dest', targetName='$targetName', accountArg=${account?.accountName ?: "null"}")

        if (dest.isBlank()) {
            SipLogger.log(TAG, "[OUTGOING-CALL-FLOW] Target number or URI is blank", false)
            lastCallError = "Please enter a phone number or SIP URI."
            return false
        }

        val chosenAcc = account ?: accountConfigs.values.firstOrNull() ?: run {
            SipLogger.log(TAG, "[OUTGOING-CALL-FLOW-ERR] Cannot place call: No SIP account configured in accountConfigs. Total: ${accountConfigs.size}", true)
            lastCallError = "No SIP account found. Please configure your SIP account in Settings -> SIP Accounts."
            return false
        }
        SipLogger.log(TAG, "[OUTGOING-CALL-FLOW][Step 2/6] Selected account: id=${chosenAcc.id}, name='${chosenAcc.accountName}', server='${chosenAcc.sipServer}'")

        // Determine destination SIP URI. DialDuo parity (formatDialUri /
        // formatSipUri): the URI handed to pjsua_call_make_call must never
        // contain whitespace. History stores display-formatted numbers
        // ("+91 97756 63225"), so sanitise here as the last line of defence
        // no matter which caller path supplied the number.
        val cleanDest = dest.filter { !it.isWhitespace() }
        val destinationUri = when {
            cleanDest.startsWith("sip:", ignoreCase = true) || cleanDest.startsWith("sips:", ignoreCase = true) -> cleanDest
            cleanDest.contains("@") -> "sip:$cleanDest"
            // FIX (1.1.17): outgoing calls use the same single resolver as
            // registration, so a call can never go to the stale domain while
            // REGISTER goes to the server (or vice versa).
            else -> "sip:$cleanDest@${SipRegistrar.resolveRegistrarHost(chosenAcc)}"
        }
        SipLogger.log(TAG, "[OUTGOING-CALL-FLOW][Step 3/6] Resolved destinationUri: '$destinationUri'")

        val callerThread = Thread.currentThread()
        SipLogger.log(TAG, "[OUTGOING-CALL-FLOW][Step 4/6] Dispatching JNI call to PJSIP thread (called from '${callerThread.name}' id=${callerThread.id})")

        return runOnPjsipThreadAndWait {
            val workerThread = Thread.currentThread()
            SipLogger.log(TAG, "[JNI-DIAGNOSTIC][1/5] Inside PJSIP worker thread: '${workerThread.name}' (id=${workerThread.id})")
            registerCurrentThreadEx()

            val ep = endpoint
            if (ep == null) {
                SipLogger.log(TAG, "[JNI-DIAGNOSTIC-ERR] PJSIP Endpoint is null! Engine uninitialized or native library failed to load", true)
                return@runOnPjsipThreadAndWait false
            }

            val isThreadRegistered = try { ep.libIsThreadRegistered() } catch (t: Throwable) { false }
            SipLogger.log(TAG, "[JNI-DIAGNOSTIC][2/5] Native thread check: libIsThreadRegistered=$isThreadRegistered")
            if (!isThreadRegistered) {
                SipLogger.log(TAG, "[JNI-DIAGNOSTIC-WARN] Current thread was NOT registered in pjlib! Registering now before JNI invocation...", true)
                try {
                    ep.libRegisterThread(workerThread.name.take(16).ifBlank { "PjsipWorker" })
                } catch (t: Throwable) {
                    SipLogger.log(TAG, "[JNI-DIAGNOSTIC-ERR] Emergency libRegisterThread failed: ${t.message}", true)
                }
            }

            val delegate = accountMap[chosenAcc.id]
            if (delegate == null) {
                // No fake dialing screen: without a live PJSIP account delegate
                // there is no call. Fail so the UI shows the error toast.
                SipLogger.log(TAG, "[JNI-DIAGNOSTIC-WARN] Account delegate for ${chosenAcc.id} not found in PJSIP accountMap (size=${accountMap.size}). Refusing to place call", true)
                lastCallError = "SIP account is not registered. Please verify your credentials in Settings -> SIP Accounts."
                return@runOnPjsipThreadAndWait false
            }

            val isAccValid = try { delegate.isValid } catch (t: Throwable) { false }
            val accId = try { delegate.id } catch (t: Throwable) { -1 }
            SipLogger.log(TAG, "[JNI-DIAGNOSTIC][3/5] Target account delegate verified: nativeAccId=$accId, isValid=$isAccValid")

            if (!isAccValid || accId < 0) {
                SipLogger.log(TAG, "[JNI-DIAGNOSTIC-WARN] Target account delegate is invalid in PJSIP (accId=$accId, isValid=$isAccValid). Aborting native call to avoid memory crash", true)
                lastCallError = "SIP account is not registered. Please verify your credentials in Settings -> SIP Accounts."
                return@runOnPjsipThreadAndWait false
            }

            var call: SipCallDelegate? = null
            try {
                SipLogger.log(TAG, "[JNI-DIAGNOSTIC][4/5] Instantiating native SipCallDelegate wrapper...")
                call = SipCallDelegate(
                    acct = delegate,
                    callId = -1,
                    callMap = callMap,
                    audioManager = audioManager
                ) { msg, isErr ->
                    SipLogger.log(TAG, msg, isErr)
                }

                val prm = CallOpParam(true).apply {
                    opt.audioCount = 1
                    opt.videoCount = 0
                }
                SipLogger.log(TAG, "[JNI-DIAGNOSTIC][5/5] Invoking native call.makeCall('$destinationUri', audioCount=1, videoCount=0)...")
                call.makeCall(destinationUri, prm)

                val callId = try { call.id } catch (t: Throwable) {
                    SipLogger.log(TAG, "[JNI-DIAGNOSTIC-WARN] call.getId() threw: ${t.message}", true)
                    0
                }
                SipLogger.log(TAG, "[JNI-DIAGNOSTIC-SUCCESS] Native makeCall completed successfully! Allocated callId=$callId")
                callMap[callId] = call

                val resolver = app.netlify.ringiva.data.CallerIdResolver.getInstance(appContext)
                // FIX (1.1.19): exact match only. The loose resolver can
                // return a last-7 / PhoneNumberUtils.compare match for a
                // partial dial, which would put a contact's name on a call
                // to a different (shorter) number. makeCall already
                // validates the name, so this fallback only fills a name
                // when none was passed at all.
                val matched = if (targetName.isNotBlank()) null else resolver.resolveExact(dest)
                val resolvedName = targetName.ifBlank { matched?.name ?: "" }
                val identity = app.netlify.ringiva.data.SipUriUtils.buildIdentity(
                    rawName = resolvedName,
                    rawNumberOrUri = dest,
                    accountName = chosenAcc.accountName,
                    resolvedContactName = resolvedName.takeIf { it.isNotBlank() }
                )

                val session = ActiveCallSession(
                    callId = callId.toString(),
                    remoteName = identity.displayName,
                    remoteNumber = identity.displayNumber.ifBlank { identity.displayName },
                    remoteSipUri = destinationUri,
                    accountName = chosenAcc.accountName,
                    isIncoming = false,
                    state = CallState.DIALING,
                    startTimeMs = System.currentTimeMillis(),
                    stats = CallQualityStats(
                        // Nothing is measured yet: codec is still negotiating
                        // and the numeric fields are null ("—" in the UI)
                        // until the stats poll fills them with live RTCP
                        // values once media is active. Network/audio route
                        // are read from the system here, not assumed.
                        codec = "Negotiating...",
                        packetLossPct = null,
                        jitterMs = null,
                        rttMs = null,
                        rtpStatus = "Dialing...",
                        networkType = currentNetworkType(),
                        audioRoute = currentAudioRouteName(),
                        isEncrypted = null,
                        encryptionType = null,
                        rating = CallQualityRating.UNAVAILABLE
                    )
                )

                Handler(Looper.getMainLooper()).post {
                    _activeCall.value = session
                    startCallTimer()
                }

                SipLogger.log(TAG, "[OUTGOING-CALL-FLOW][Step 6/6] Active call session established: callId=$callId")
                lastCallError = null
                true
            } catch (e: Throwable) {
                val errorDetails = if (e is org.pjsip.pjsua2.Error) {
                    "PJSIP Native Error: status=${e.status}, title='${e.title}', reason='${e.reason}', src='${e.srcFile}:${e.srcLine}', info='${e.info()}'"
                } else {
                    "Exception: ${e.javaClass.simpleName} - ${e.message}"
                }
                // Native PJSIP errors surface through JNI as
                // java.lang.RuntimeException whose message is the native
                // Error.info() text ("Title: pjsua_call_make_call(...)\n
                // Reason: ..."), so the org.pjsip.pjsua2.Error branch below
                // never fires for them. Never show that native signature to
                // the user: show the human-readable Reason line instead
                // (DialDuo shows only a plain message, never the native text).
                val userFacingError = if (e is org.pjsip.pjsua2.Error) {
                    "SIP Error (${e.status}): ${e.reason.ifBlank { e.title }}"
                } else {
                    val reason = e.message
                        ?.lines()
                        ?.firstOrNull { it.trim().startsWith("Reason:", ignoreCase = true) }
                        ?.substringAfter(":", "")
                        ?.trim()
                        .orEmpty()
                    if (reason.isNotBlank()) "Call failed: $reason"
                    else "Call setup failed. Please check the number and your SIP account."
                }
                lastCallError = userFacingError
                SipLogger.log(TAG, "[JNI-DIAGNOSTIC-CRASH-SOURCE] Native makeCall failed! $errorDetails", true)
                Log.e(TAG, "[JNI-DIAGNOSTIC-CRASH-SOURCE] Stacktrace:", e)

                // Clean up partially instantiated native call to avoid memory/pointer leaks
                try {
                    call?.delete()
                } catch (delErr: Throwable) {
                    SipLogger.log(TAG, "[JNI-DIAGNOSTIC-CLEANUP] Failed to cleanup aborted call: ${delErr.message}", true)
                }
                false
            }
        } ?: false
    }

    fun answerIncomingCall() {
        val incoming = _incomingCall.value ?: return
        val callIdInt = incoming.callId.toIntOrNull() ?: return
        SipLogger.log(TAG, "answerIncomingCall: callId=$callIdInt")

        runOnPjsipThread {
            registerCurrentThreadEx()
            val call = callMap[callIdInt]
            if (call != null) {
                try {
                    val prm = CallOpParam().apply {
                        statusCode = pjsip_status_code.PJSIP_SC_OK
                    }
                    call.answer(prm)
                    Handler(Looper.getMainLooper()).post {
                        val connectedSession = incoming.copy(
                            state = CallState.CONNECTED,
                            connectTimeMs = System.currentTimeMillis()
                        )
                        _activeCall.value = connectedSession
                        _incomingCall.value = null
                        startCallTimer()
                        // The user may have answered from the in-app
                        // screen, which bypasses the Telecom
                        // Connection — tell Telecom the call is now
                        // active so the system stops showing it as
                        // ringing. No-op when answered from the
                        // system UI (already active there).
                        VoipConnectionService.markConnectionActive(callIdInt)
                    }
                    audioRouter?.routeAudioToDefault()
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "Failed to answer call $callIdInt: ${e.message}", true)
                }
            }
        }
    }

    fun rejectIncomingCall() {
        val incoming = _incomingCall.value ?: lastActiveSessionForHistory
        if (incoming != null) {
            val key = "${incoming.callId}-${incoming.startTimeMs}"
            if (recordedCallHistoryKeys.add(key)) {
                val resolver = app.netlify.ringiva.data.CallerIdResolver.getInstance(appContext)
                // Never store a raw SIP URI as the caller name (PJSIP
                // hands the URI in bracketed/unbracketed forms) and
                // never store the number twice as name + number.
                val finalName = app.netlify.ringiva.data.SipUriUtils.historyStoreName(
                    incoming.remoteName,
                    incoming.remoteNumber,
                    resolver.resolve(incoming.remoteNumber)?.name
                )
                val record = CallRecordEntity(
                    callerName = finalName,
                    callerNumber = incoming.remoteNumber,
                    sipUri = incoming.remoteSipUri,
                    accountName = incoming.accountName,
                    callType = "Rejected",
                    timestamp = incoming.startTimeMs,
                    durationSeconds = 0,
                    sipResponse = "603 Declined by user",
                    transport = transportForAccount(incoming.accountName),
                    codec = incoming.stats.codec ?: "Unknown",
                    networkType = incoming.stats.networkType
                )
                engineScope.launch(Dispatchers.IO) {
                    try {
                        if (::appContext.isInitialized) {
                            RingivaDatabase.getInstance(appContext).callRecordDao().insertCall(record)
                            SipLogger.log(TAG, "Persisted rejected incoming call record for ${record.callerNumber}")
                        }
                    } catch (e: Throwable) {
                        SipLogger.log(TAG, "Failed to persist rejected call: ${e.message}", true)
                    }
                }
            }
        }
        releaseIncomingWakeLock()
        val incomingSession = _incomingCall.value ?: return
        val callIdInt = incomingSession.callId.toIntOrNull() ?: return
        SipLogger.log(TAG, "rejectIncomingCall: callId=$callIdInt")

        runOnPjsipThread {
            registerCurrentThreadEx()
            val call = callMap[callIdInt]
            if (call != null) {
                try {
                    val prm = CallOpParam().apply {
                        statusCode = pjsip_status_code.PJSIP_SC_DECLINE
                    }
                    call.hangup(prm)
                } catch (_: Throwable) {}
            }
            Handler(Looper.getMainLooper()).post {
                _incomingCall.value = null
                // Decline from the in-app screen bypasses the Telecom
                // Connection — drop the system-side connection too,
                // or it keeps showing a ringing call.
                VoipConnectionService.disconnectConnection(callIdInt, DisconnectCause.REJECTED)
            }
        }
    }

    fun endCall() {
        val session = _activeCall.value ?: _incomingCall.value ?: lastActiveSessionForHistory ?: return
        lastActiveSessionForHistory = session
        val callIdInt = session.callId.toIntOrNull() ?: return
        SipLogger.log(TAG, "endCall: callId=$callIdInt")

        runOnPjsipThread {
            registerCurrentThreadEx()
            val call = callMap[callIdInt]
            if (call != null) {
                try {
                    val prm = CallOpParam(true)
                    call.hangup(prm)
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "call.hangup error: ${e.message}", true)
                }
            }
            stopCallTimer()
            if (::appContext.isInitialized && RecordingManager.isRecordingActive()) {
                RecordingManager.stopRecording(appContext)
            }
            audioRouter?.restoreAudio()
        }
        // Dismiss the call screen IMMEDIATELY: the hangup is already
        // queued on the PJSIP thread above. Waiting 600 ms here made
        // the End button look late — the screen lingered after the
        // tap. History is safe: lastActiveSessionForHistory is set
        // above, and onCallDisconnectedInternal records from it.
        _activeCall.value = null
        _incomingCall.value = null
    }

    fun toggleMute(): Boolean {
        val current = _activeCall.value?.isMuted ?: false
        val newMute = !current
        // Optimistic UI: show the new state on this tap, immediately.
        // Before this, the button only changed colour after the PJSIP
        // round-trip (call.info + adjustTxLevel on the worker thread),
        // so the tap looked late. The engine confirms it below, and
        // SipAudioController reverts this if the engine call fails.
        updateActiveCallSession { it.copy(isMuted = newMute) }
        SipAudioController.setMute(newMute)
        return newMute
    }

    fun toggleSpeaker(): Boolean {
        val current = _activeCall.value?.isSpeakerOn ?: false
        val newSpeaker = !current
        audioRouter?.routeAudioToSpeaker(newSpeaker)
        return newSpeaker
    }

    fun toggleHold(): Boolean {
        val current = _activeCall.value?.isOnHold ?: false
        val newHold = !current
        // Optimistic UI, same as toggleMute: the button shows the new
        // state on the tap, and SipAudioController reverts it if the
        // engine call fails.
        updateActiveCallSession { it.copy(isOnHold = newHold) }
        SipAudioController.setHold(newHold)
        return newHold
    }

    fun toggleBluetooth(): Boolean {
        val current = _activeCall.value?.isBluetoothOn ?: false
        val newBt = !current
        if (newBt) {
            audioRouter?.routeAudioToBluetooth()
        } else {
            audioRouter?.routeAudioToEarpiece()
        }
        return newBt
    }

    fun sendDtmf(digit: Char) {
        SipAudioController.dialDtmf(digit.toString())
    }

    fun transferCall(targetUri: String, isAttended: Boolean = false): Boolean {
        // isAttended is accepted for API compatibility; only blind transfer is
        // implemented (as before) — it is not used to claim success.
        val callIdInt = _activeCall.value?.callId?.toIntOrNull() ?: run {
            lastCallError = "No active call to transfer."
            SipLogger.log(TAG, "transferCall failed: no active call", true)
            return false
        }
        val dest = targetUri.trim()
        if (dest.isBlank()) {
            lastCallError = "Enter a transfer target."
            return false
        }
        return runOnPjsipThreadAndWait {
            registerCurrentThreadEx()
            val call = callMap[callIdInt] ?: run {
                lastCallError = "No active call to transfer."
                SipLogger.log(TAG, "transferCall failed: call $callIdInt is not in callMap", true)
                return@runOnPjsipThreadAndWait false
            }
            try {
                val prm = CallOpParam(true)
                val target = if (dest.startsWith("sip:")) dest else "sip:$dest"
                call.xfer(target, prm)
                SipLogger.log(TAG, "Call transferred to $target")
                true
            } catch (e: Throwable) {
                lastCallError = "Call transfer failed: ${e.message ?: "Unknown error"}"
                SipLogger.log(TAG, "transferCall error: ${e.message}", true)
                false
            }
        } ?: false
    }

    fun sendDtmf(digit: String) {
        SipAudioController.dialDtmf(digit)
    }

    fun toggleRecording(): Boolean {
        val active = _activeCall.value ?: return false
        return if (!RecordingManager.isRecordingActive()) {
            // FIX (1.1.15): create the native recorder on the registered
            // PJSIP thread, never on the calling (main) thread — pjlib
            // aborts the process when called from an unregistered thread,
            // which is what killed the app on every Record tap. Every
            // other in-call action already routes through this thread.
            val recorder = runOnPjsipThreadAndWait {
                registerCurrentThreadEx()
                RecordingManager.startRecording(
                    appContext,
                    active.callId,
                    active.remoteNumber,
                    active.remoteName
                )
            }
            val success = recorder != null
            if (success) {
                // The media bridge was built when the call connected —
                // before the user tapped Record — so connect the
                // recorder to the live call now (onCallMediaState will
                // not fire again). Runs on the PJSIP thread: it reads
                // call media. If the media is not up yet, the
                // media-state hook attaches when it connects.
                runOnPjsipThread {
                    registerCurrentThreadEx()
                    RecordingManager.attachToActiveCall()
                }
            }
            updateActiveCallSession { it.copy(isRecording = success) }
            success
        } else {
            // FIX (1.1.15): stop the native recorder on the registered
            // PJSIP thread too — deleting it from the main thread trips
            // the same pjlib thread-registration assertion.
            runOnPjsipThreadAndWait {
                registerCurrentThreadEx()
                RecordingManager.stopRecording(appContext)
            }
            updateActiveCallSession { it.copy(isRecording = false) }
            false
        }
    }

    internal fun updateActiveCallSession(block: (ActiveCallSession) -> ActiveCallSession) {
        val current = _activeCall.value ?: return
        _activeCall.value = block(current)
    }

    internal fun setIncomingCallSession(session: ActiveCallSession?) {
        _incomingCall.value = session
        if (session != null) {
            lastActiveSessionForHistory = session
            acquireIncomingWakeLock()
        }
    }

    internal fun setAccountStatus(accountId: Long, status: String) {
        val map = _accountStatuses.value.toMutableMap()
        map[accountId] = status
        _accountStatuses.value = map
    }

    internal fun onCallDisconnectedInternal(callId: Int, statusCode: Int, reasonMsg: String) {
        stopCallTimer()
        resetAppliedEcState()
        SipAudioController.clearPendingDtmf()
        releaseIncomingWakeLock()
        if (::appContext.isInitialized && RecordingManager.isRecordingActive()) {
            RecordingManager.stopRecording(appContext)
        }
        audioRouter?.restoreAudio()

        val session = _activeCall.value ?: _incomingCall.value ?: lastActiveSessionForHistory
        // The SIP call ended without the Telecom Connection being
        // told — e.g. the caller hung up while still ringing, or the
        // user answered/declined from the in-app screen. Drop the
        // system-side connection too, or the system keeps a stale
        // ringing/ongoing call. No-op when no connection exists
        // (outgoing calls are driven by VoipConnectionService's own
        // tracker, and onDisconnect already removed its connection).
        val disconnectCause = if (session?.isIncoming == true && session.state == CallState.INCOMING) {
            DisconnectCause.MISSED
        } else {
            DisconnectCause.REMOTE
        }
        VoipConnectionService.disconnectConnection(callId, disconnectCause)
        if (session != null) {
            val key = "${session.callId}-${session.startTimeMs}"
            if (recordedCallHistoryKeys.add(key)) {
                val now = System.currentTimeMillis()
                val duration = if (session.connectTimeMs > 0L) {
                    ((now - session.connectTimeMs) / 1000L).coerceAtLeast(0L)
                } else {
                    session.durationSeconds
                }

                val callType = when {
                    session.isIncoming && duration > 0L -> "Incoming"
                    session.isIncoming && (statusCode == 603 || statusCode == 486) -> "Rejected"
                    session.isIncoming -> "Missed"
                    !session.isIncoming && duration > 0L -> "Outgoing"
                    !session.isIncoming && (statusCode == 603 || duration == 0L) -> "Cancelled"
                    else -> "Failed"
                }

                val resolver = app.netlify.ringiva.data.CallerIdResolver.getInstance(appContext)
                // Never store a raw SIP URI as the caller name (see
                // historyStoreName) and never store the number twice.
                // FIX (1.1.19): exact match only — a partial dial must
                // never store a contact's name against the partial number.
                val finalName = app.netlify.ringiva.data.SipUriUtils.historyStoreName(
                    session.remoteName,
                    session.remoteNumber,
                    resolver.resolveExact(session.remoteNumber)?.name
                )
                val record = CallRecordEntity(
                    callerName = finalName,
                    callerNumber = session.remoteNumber,
                    sipUri = session.remoteSipUri,
                    accountName = session.accountName,
                    callType = callType,
                    timestamp = session.startTimeMs,
                    durationSeconds = duration,
                    // Real SIP status from the disconnect, never "200 OK"
                    // synthesised from the call duration.
                    sipResponse = if (statusCode > 0) "$statusCode $reasonMsg" else reasonMsg,
                    transport = transportForAccount(session.accountName),
                    codec = session.stats.codec ?: "Unknown",
                    networkType = session.stats.networkType
                )

                engineScope.launch(Dispatchers.IO) {
                    try {
                        if (::appContext.isInitialized) {
                            val db = RingivaDatabase.getInstance(appContext)
                            db.callRecordDao().insertCall(record)
                            SipLogger.log(TAG, "Persisted call history record: $callType for ${record.callerNumber} ($duration s)")
                        }
                    } catch (e: Throwable) {
                        SipLogger.log(TAG, "Failed to persist call history: ${e.message}", true)
                    }
                }
            }
        }

        Handler(Looper.getMainLooper()).postDelayed({
            if (_activeCall.value?.callId == callId.toString()) {
                _activeCall.value = null
            }
            if (_incomingCall.value?.callId == callId.toString()) {
                _incomingCall.value = null
            }
            lastActiveSessionForHistory = null
        }, 1200L)
    }

    private fun startCallTimer() {
        durationJob?.cancel()
        durationJob = engineScope.launch {
            while (isActive) {
                delay(1000L)
                val session = _activeCall.value ?: break
                if (session.state == CallState.CONNECTED) {
                    val connectTime = if (session.connectTimeMs > 0L) session.connectTimeMs else System.currentTimeMillis()
                    val dur = ((System.currentTimeMillis() - connectTime) / 1000L).coerceAtLeast(0L)
                    _activeCall.value = session.copy(
                        durationSeconds = dur,
                        // FIX (1.1.18): the in-call screen shows a live
                        // recording timer under Stop Rec. The field
                        // existed on the session but was never written,
                        // so it always read 0. Fill it from the
                        // recorder's real start time on the same 1 s
                        // tick as the call timer; 0 when not recording.
                        recordingDurationMs = if (session.isRecording) RecordingManager.recordingElapsedMs() else 0L
                    )
                }
            }
        }
    }

    private fun stopCallTimer() {
        durationJob?.cancel()
        durationJob = null
    }

    fun setRecording(isRecording: Boolean) {
        updateActiveCallSession { it.copy(isRecording = isRecording) }
    }

    /**
     * Executes a real SIP registration test for [account], returns detailed report.
     * Every reported field is measured, never fabricated: the IP comes from a
     * real DNS lookup, the status code is the one PJSIP's onRegState reported
     * for THIS attempt, and there is no server banner because PJSIP does not
     * expose one (the dialog hides the banner row when it is blank).
     *
     * FIX (1.1.17): the host is resolved with the same single resolver as
     * registration (SipRegistrar), the report carries the real registrar URI,
     * and the wait is epoch-tracked — it waits for the NEW delegate's
     * onRegState, never for a stale status left by the old delegate. If no
     * response arrives within 3 s the report says so ("Registering") instead
     * of dressing a stale failure up as this test's result.
     */
    suspend fun testRegistration(
        account: SipAccountEntity,
        overridePassword: String? = null
    ): TestRegistrationReport =
        withContext(Dispatchers.IO) {
            val host = SipRegistrar.resolveRegistrarHost(account)
            val uri = SipRegistrar.registrarUri(account)
            if (host.isBlank()) {
                return@withContext TestRegistrationReport(
                    success = false,
                    statusCode = 0,
                    reasonPhrase = "Configuration Error",
                    rttMs = 0,
                    resolvedIp = "None",
                    serverBanner = "",
                    transport = account.transport,
                    errorMessage = "SIP Server/Domain is empty",
                    registrarUri = uri
                )
            }

            // Real DNS resolution (was: the hostname string reported as the IP).
            val dns = DnsResolver.resolve(host)
            val resolvedIp = dns.ipv4Addresses.firstOrNull()
                ?: dns.ipv6Addresses.firstOrNull()
                ?: "Unresolved"

            val startMs = System.currentTimeMillis()
            val added = addAccount(account, overridePassword)
            if (!added) {
                // addAccount already set the specific status (e.g. "Password
                // Unreadable") and lastCallError on its failure path; report
                // that, never a generic string and never a stale map entry.
                val finalStatus = accountStatuses.value[account.id]
                    ?.takeIf { it == "Password Unreadable" } ?: "Failed"
                return@withContext TestRegistrationReport(
                    success = false,
                    statusCode = 0,
                    reasonPhrase = finalStatus,
                    rttMs = System.currentTimeMillis() - startMs,
                    resolvedIp = resolvedIp,
                    serverBanner = "",
                    transport = account.transport,
                    errorMessage = lastCallError ?: "Registration ended in state: $finalStatus",
                    registrarUri = uri
                )
            }

            // Wait up to 3 seconds for THIS attempt's onRegState, tracked by
            // epoch — never the stale map entry of a deleted delegate.
            val epoch = currentRegEpoch(account.id)
            var event = regEventFor(account.id, epoch)
            var checks = 0
            while (checks < 6 && (event == null || event.status == "Registering" || event.status == "Unregistered")) {
                delay(500L)
                event = regEventFor(account.id, epoch)
                checks++
            }
            val rtt = System.currentTimeMillis() - startMs
            val finalStatus = event?.status ?: "Registering"
            val isSuccess = finalStatus == "Registered"
            val realCode = event?.code ?: 0

            TestRegistrationReport(
                success = isSuccess,
                statusCode = realCode,
                reasonPhrase = finalStatus,
                rttMs = rtt,
                resolvedIp = resolvedIp,
                serverBanner = "",
                transport = account.transport,
                errorMessage = if (isSuccess) {
                    null
                } else if (finalStatus == "Registering") {
                    "No SIP response yet — registration still in progress; the account keeps retrying."
                } else if (dns.error != null && resolvedIp == "Unresolved") {
                    "DNS resolution failed for $host: ${dns.error}"
                } else {
                    "Registration ended in state: $finalStatus"
                },
                registrarUri = uri
            )
        }

    /**
     * The account's actual transport for call-history records ("Unknown" when
     * the account is not loaded — never a hardcoded "UDP").
     */
    internal fun transportForAccount(accountName: String): String =
        accountConfigs.values.firstOrNull { it.accountName == accountName }
            ?.transport?.uppercase()?.takeIf { it.isNotBlank() } ?: "Unknown"

    /**
     * Real current network transport from the system (Wi-Fi / Mobile Data /
     * Ethernet), "—" when there is no active network. Used for call stats so
     * the value is measured, not assumed.
     */
    internal fun currentNetworkType(): String {
        if (!::appContext.isInitialized) return "—"
        return try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val caps = cm?.getNetworkCapabilities(cm.activeNetwork) ?: return "—"
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile Data"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                else -> "—"
            }
        } catch (_: Throwable) {
            "—"
        }
    }

    /**
     * Real current audio route from AudioManager (Speaker / Bluetooth /
     * Earpiece), "—" when it cannot be determined.
     */
    internal fun currentAudioRouteName(): String {
        if (!::audioManager.isInitialized) return "—"
        return try {
            when {
                audioManager.isSpeakerphoneOn -> "Speaker"
                audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    .any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO } -> "Bluetooth"
                else -> "Earpiece"
            }
        } catch (_: Throwable) {
            "—"
        }
    }

    /**
     * Lists ONLY the codecs the PJSIP engine actually reports via
     * [Endpoint.codecEnum], applies the persisted enable/disable state to the
     * engine via [Endpoint.codecSetPriority] (0 = disabled, otherwise a
     * descending priority preserving the metadata order), and returns the
     * applied list. Returns null when the endpoint is not running.
     * A codec whose priority cannot be applied is left out of the returned
     * list (its toggle disappears) and the failure is logged.
     */
    fun getEngineCodecs(): List<SipCodec>? {
        return runOnPjsipThreadAndWait<List<SipCodec>?> {
            registerCurrentThreadEx()
            val ep = endpoint ?: return@runOnPjsipThreadAndWait null
            val disabled = try {
                app.netlify.ringiva.data.preferences.RingivaPreferences(appContext).getDisabledCodecIds()
            } catch (_: Throwable) {
                emptySet()
            }
            val reported = try {
                val vec = ep.codecEnum()
                // NOTE: CodecInfoVector extends java.util.AbstractList, so
                // Kotlin exposes `size` as a property, not a method:
                // vec.size() fails ("expression 'size' of type 'Int' cannot
                // be invoked as a function"). Use the property / operator.
                val count = try { vec.size } catch (_: Throwable) { 0 }
                val ids = (0 until count).mapNotNull { i ->
                    try { vec[i]?.codecId } catch (_: Throwable) { null }
                }.filter { it.isNotBlank() }
                ids
            } catch (e: Throwable) {
                SipLogger.log(TAG, "codecEnum failed: ${e.message}", true)
                return@runOnPjsipThreadAndWait null
            }
            val pairs = reported.mapNotNull { engineId ->
                val meta = CodecRegistry.metadataForEngineCodec(engineId)
                if (meta == null) {
                    SipLogger.log(TAG, "Codec $engineId reported by PJSIP has no metadata; leaving it at the engine default priority with no toggle", false)
                    null
                } else {
                    meta to engineId
                }
            }.sortedBy { (meta, _) -> meta.priority }
            val out = mutableListOf<SipCodec>()
            for ((index, pair) in pairs.withIndex()) {
                val (meta, engineId) = pair
                val isEnabled = !disabled.contains(meta.id)
                val priority: Short = if (isEnabled) {
                    (100 - index).coerceAtLeast(1).toShort()
                } else {
                    0
                }
                try {
                    ep.codecSetPriority(engineId, priority)
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "codecSetPriority failed for $engineId: ${e.message}; removing its toggle", true)
                    continue
                }
                out.add(meta.copy(isEnabled = isEnabled))
            }
            out
        }
    }

    /**
     * Re-applies the persisted codec enable/disable state to the engine.
     * Call after endpoint init and whenever the toggles change.
     */
    fun applyCodecPriorities() {
        getEngineCodecs()
    }

    /**
     * The user's echo-cancellation preference (default ON). Read from
     * SharedPreferences; true when the engine has never been configured.
     */
    fun isEchoCancellationEnabled(): Boolean = try {
        app.netlify.ringiva.data.preferences.RingivaPreferences(appContext).isEchoCancellationEnabled()
    } catch (_: Throwable) {
        true
    }

    /**
     * Applies the user's AEC preference to the running engine via
     * AudDevManager.setEcOptions(tail, options). Runs on the PJSIP thread.
     * Only re-applies when the desired tail differs from the last applied
     * one — setEcOptions restarts the sound device, so calling it on every
     * call event would stutter the audio. Callers: setEchoCancellation
     * (preference change), SipCallDelegate.onCallMediaState (once per call,
     * after the sound device is open — pjsua only honours EC when the
     * device opens, and init-time medConfig was observed not to stick).
     */
    fun applyEchoCancellation() {
        // Thread-aware: callers on the PJSIP thread (handleIpChange,
        // onCallMediaState) need the EC applied BEFORE the next step
        // (bridge re-establishment), not queued behind it.
        if (Thread.currentThread() === pjsipThread) {
            applyEchoCancellationLocked()
        } else {
            runOnPjsipThread { applyEchoCancellationLocked() }
        }
    }

    /** The actual setEcOptions call. Must run on the PJSIP thread. */
    private fun applyEchoCancellationLocked() {
        registerCurrentThreadEx()
        val enabled = isEchoCancellationEnabled()
        val tail = if (enabled) EC_TAIL_MS else 0
        if (lastAppliedEcTailMs == tail) return
        try {
            val adm = endpoint?.audDevManager() ?: return
            adm.setEcOptions(tail, 0)
            lastAppliedEcTailMs = tail
            SipLogger.log(
                TAG,
                if (enabled) "Echo cancellation enabled (Speex AEC, ${tail}ms tail)"
                else "Echo cancellation disabled by user preference",
                false
            )
        } catch (e: Throwable) {
            SipLogger.log(TAG, "setEcOptions failed: ${e.message}", true)
        }
    }

    /**
     * Sets the AEC preference and applies it to the running engine
     * immediately. Called by the Settings → Call Quality toggle.
     */
    fun setEchoCancellation(enabled: Boolean) {
        try {
            app.netlify.ringiva.data.preferences.RingivaPreferences(appContext)
                .setEchoCancellationEnabled(enabled)
        } catch (_: Throwable) {}
        applyEchoCancellation()
    }

    /** Forgets the last-applied EC tail so the next call re-applies it once
     *  when its media becomes active. Called on call disconnect. */
    internal fun resetAppliedEcState() {
        lastAppliedEcTailMs = null
    }
}
