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
import kotlinx.coroutines.flow.update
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
     * PJSIP software echo-canceller tails, in milliseconds. The
     * canceller is the Speex AEC: the only software EC compiled into
     * libpjsua2.so (no WebRTC AEC in this build, verified from the
     * .so's strings).
     *
     * FIX (1.1.23): the full 200 ms tail everywhere, running on top of
     * the phone HAL's own AEC/NS/AGC (MODE_IN_COMMUNICATION),
     * double-processed the TX path: the remote party heard Samim's
     * voice garbled/cut/tangled on both earpiece and loudspeaker.
     * v1.1.23 turned software EC off by default; Samim's phone test
     * confirmed clear speech but a slight echo, and he ordered echo
     * cancellation ON by default. FIX (1.1.24): AEC is ON by default
     * with a route-aware tail — full 200 ms only on the loudspeaker,
     * gentle 80 ms on earpiece/wired/Bluetooth (see
     * EchoCancellationPolicy). The Settings toggle stays: OFF turns
     * software EC fully off on all routes.
     */
    const val EC_TAIL_SPEAKER_MS =
        app.netlify.ringiva.data.preferences.EchoCancellationPolicy.EC_TAIL_SPEAKER_MS

    /** Tail length last applied via AudDevManager.setEcOptions, or null if
     *  never applied in this process. Used so applyEchoCancellation only
     *  re-applies when the desired state changes — setEcOptions restarts
     *  the sound device, so it must never be called repeatedly. NOT reset
     *  on disconnect (FIX 1.1.23): the guard also reads the device's
     *  actual ecTail, so a per-call re-apply is a no-op when the state
     *  already matches instead of restarting the device every call. */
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

    /**
     * The route the user explicitly chose for the current call (FIX
     * 1.1.23, DialDuo 9a6e550), set from AudioRouteManager.setRoute —
     * the single choke point for toggle, chooser and programmatic
     * sets. SipAudioRouter.routeAudioToDefault honours it, so an
     * explicit earpiece choice is no longer overridden by
     * auto-Bluetooth when the call connects. Cleared on disconnect so
     * the next call starts from the default again.
     */
    @Volatile
    var preferredAudioRoute: app.netlify.ringiva.audio.AudioDeviceRoute? = null
        private set

    fun setPreferredAudioRoute(route: app.netlify.ringiva.audio.AudioDeviceRoute?) {
        preferredAudioRoute = route
    }

    /** True only when the native endpoint and Android audio manager are
     *  both ready for an incoming-call delegate to be created safely. */
    internal fun isReadyForIncomingCall(): Boolean =
        endpoint != null && ::audioManager.isInitialized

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

    /**
     * FIX (1.1.25, R-05): process network binding held across a
     * network-switch rebuild until registration answers or a timeout
     * — the old code unbound in a finally block before the async
     * REGISTER necessarily egressed on the new interface.
     * [boundNetworkGeneration] invalidates stale timeout releases.
     */
    private val boundNetworkGeneration = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile
    private var processBoundToNetwork: Boolean = false

    private fun releaseProcessNetworkBinding(generation: Int) {
        if (boundNetworkGeneration.get() != generation) return
        if (!processBoundToNetwork) return
        processBoundToNetwork = false
        try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE)
                as? ConnectivityManager
            cm?.bindProcessToNetwork(null)
            SipLogger.log(TAG, "Released process network binding (gen=$generation)", false)
        } catch (_: Throwable) {}
    }

    /** Called by SipAccountDelegate.onRegState after setAccountStatus. */
    internal fun recordRegEvent(accountId: Long, status: String, code: Int) {
        val epoch = regEpoch[accountId] ?: 0
        regEvents[accountId] = RegEvent(epoch, status, code, System.currentTimeMillis())
        // Registration answered on the new interface: the binding
        // has done its job (R-05).
        if (processBoundToNetwork && status != "Registering") {
            releaseProcessNetworkBinding(boundNetworkGeneration.get())
        }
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

    // FIX (1.1.23, DialDuo 6ee2d6b): guard thread creation — the old
    // unsynchronised check-then-create let two concurrent init() callers
    // create two HandlerThreads and orphan one while pjsipHandler
    // pointed at the other.
    private val pjsipThreadLock = Any()

    private fun ensurePjsipThread() {
        synchronized(pjsipThreadLock) {
            if (pjsipThread != null && pjsipThread?.isAlive == true && pjsipHandler != null) return
            val t = HandlerThread("RingivaPjsipThread").apply { start() }
            pjsipThread = t
            pjsipHandler = Handler(t.looper)
            pjsipHandler?.post {
                registerCurrentThreadEx()
                SipLogger.log(TAG, "PJSIP worker thread ready: ${Thread.currentThread().name}")
            }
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

            // FIX (1.1.23, DialDuo 1f34fea): track the created native
            // endpoint so a failure after libCreate() cleans it up
            // instead of leaking a half-initialised native endpoint
            // that a later init() would retry on top of.
            var createdEndpoint: Endpoint? = null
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
                createdEndpoint = ep
                ep.libCreate()

                val epCfg = EpConfig().apply {
                    logConfig.level = 4
                    logConfig.consoleLevel = 4

                    medConfig.apply {
                        clockRate = 16000
                        sndClockRate = 48000
                        // Echo cancellation: medConfig ecTailLen stays
                        // 0 at endpoint creation so the device never
                        // starts in the 200 ms state (FIX 1.1.23/1.1.24).
                        // The per-call policy applies the route-aware
                        // tail before bridging (AEC ON by default since
                        // 1.1.24: 200 ms loudspeaker, gentle 80 ms
                        // earpiece/wired/Bluetooth; Settings toggle OFF
                        // = software EC fully off). ecOptions 0 =
                        // PJMEDIA_ECHO_DEFAULT; this PJSIP generation
                        // has no flag to disable the Speex
                        // preprocess/suppressor separately.
                        ecOptions = 0
                        ecTailLen = 0
                        noVad = true
                        // DialDuo parity (FIX 1.1.23): quality 8,
                        // jbMaxPre 200 (was unset = PJSIP default).
                        quality = 8
                        channelCount = 1
                        audioFramePtime = 20
                        jbInit = 60
                        jbMinPre = 60
                        jbMaxPre = 200
                        jbMax = 400
                    }

                    uaConfig.apply {
                        // Real app version from the build (was a hardcoded "Ringiva/2.0").
                        userAgent = "Ringiva/${BuildConfig.VERSION_NAME} (Android; Kotlin)"
                        // FIX (1.1.25, R-04): one live call + one
                        // being busy-rejected is all the single call
                        // UI can own; 4 let orphaned calls pile up.
                        maxCalls = 2
                        // FIX (1.1.23, DialDuo 5363a0d): NO endpoint
                        // STUN servers here. PJSIP probes uaConfig
                        // STUN servers synchronously during libInit(),
                        // stalling the PJSIP thread 10–16+ s on networks
                        // that drop UDP STUN and timing out engine init
                        // / account setup. Signalling STUN is already
                        // disabled per account (sipStunUse), so the
                        // endpoint list bought nothing. If ICE/TURN is
                        // ever wired per account, STUN returns via the
                        // account config, not endpoint uaConfig.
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
                // Clean up the half-created native endpoint (see above)
                // so a later init() starts from a clean state — but
                // only if it never became the live endpoint. If
                // `endpoint` was already assigned, init effectively
                // succeeded and the live endpoint must be left alone.
                val failed = createdEndpoint
                if (failed != null && endpoint !== failed) {
                    try { failed.libDestroy() } catch (_: Throwable) {}
                    try { failed.delete() } catch (_: Throwable) {}
                }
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
        val result = runOnPjsipThreadAndWait {
            addAccountOnPjsipThread(account, overridePassword)
        }
        if (result == null) {
            // FIX (1.1.23, DialDuo 10a8b87): a busy/timed-out PJSIP
            // thread used to return false silently and leave whatever
            // stale badge was already showing. Say so honestly. Do
            // not overwrite a more specific status the worker may have
            // set before timing out (Password Unreadable / Needs
            // Attention / Authentication Failed).
            val currentStatus = _accountStatuses.value[account.id]
            val msg = "SIP engine busy — account update timed out. Please try again."
            lastCallError = msg
            SipLogger.log(TAG, "addAccount ${account.id}: PJSIP thread busy/timed out", true)
            if (currentStatus != "Password Unreadable" &&
                currentStatus != "Needs Attention" &&
                currentStatus != "Authentication Failed"
            ) {
                setAccountStatus(account.id, "Engine Busy")
                if (::appContext.isInitialized) {
                    engineScope.launch {
                        try {
                            RingivaDatabase.getInstance(appContext).sipAccountDao()
                                .updateRegistrationStatus(
                                    account.id, "Engine Busy", msg, 0,
                                    System.currentTimeMillis()
                                )
                        } catch (_: Throwable) {}
                    }
                }
            }
            return false
        }
        return result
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

        // FIX (1.1.23, DialDuo 5363a0d): validate at entry, before
        // touching the old delegate. Boot load already marks unusable
        // rows "Needs Attention"; this is defence in depth for the
        // save/test paths — fail cleanly with the honest reason
        // instead of creating a broken account that times out.
        val problem = SipRegistrar.validationProblem(acc)
        if (problem != null) {
            lastCallError = problem
            SipLogger.log(TAG, "addAccount ${acc.id}: $problem; keeping last-good delegate", true)
            setAccountStatus(acc.id, "Needs Attention")
            return false
        }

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
            // FIX (1.1.25, m-10): create + pin the transport BEFORE
            // deleting the old delegate. If the transport cannot be
            // created (e.g. TLS CA bundle unavailable), fail honestly
            // and keep the last-good delegate — the old code left the
            // account unpinned and PJSIP could register it over a
            // different (plaintext) transport.
            val tpId = transportManager.createTransport(ep, acc.transport, appContext) { msg, isErr ->
                SipLogger.log(TAG, msg, isErr)
            }
            if (tpId < 0) {
                val msg = "Could not create ${acc.transport.uppercase()} transport — account not registered."
                lastCallError = msg
                SipLogger.log(TAG, "addAccount ${acc.id}: $msg Keeping last-good delegate", true)
                setAccountStatus(acc.id, "Transport Failed")
                engineScope.launch {
                    try {
                        RingivaDatabase.getInstance(appContext).sipAccountDao()
                            .updateRegistrationStatus(acc.id, "Transport Failed", msg, 0, System.currentTimeMillis())
                    } catch (_: Throwable) {}
                }
                return false
            }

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
            // FIX (1.1.23): one sanitised proxy URI from SipRegistrar
            // (scheme/userinfo/whitespace stripped, no duplicate
            // ;transport=). Null = no proxy configured.
            val proxyUri = SipRegistrar.proxyUri(acc)

            // FIX (1.1.25, M-22): idUri domain is the account's SIP
            // domain when present, not the registrar host — split
            // domain/registrar providers 403/mis-bill otherwise. For
            // Alliance (domain == server) this is a no-op.
            val idDomain = SipRegistrar.cleanHost(acc.sipDomain).ifBlank { cleanDomain }
            // FIX (1.1.25, R-13): saved Advanced settings reach PJSIP
            // via AccountConfigPolicy (expiry/keep-alive/display name),
            // clamped, current defaults preserved.
            val effective = app.netlify.ringiva.data.AccountConfigPolicy.effective(
                acc, idDomain, BuildConfig.VERSION_NAME
            )
            val acfg = AccountConfig().apply {
                idUri = effective.idUri

                regConfig.registrarUri = registrarUri

                regConfig.timeoutSec = effective.timeoutSec.toLong()
                regConfig.retryIntervalSec = effective.retryIntervalSec.toLong()
                regConfig.firstRetryIntervalSec = effective.firstRetryIntervalSec.toLong()
                regConfig.delayBeforeRefreshSec = effective.delayBeforeRefreshSec.toLong()

                try {
                    // FIX (1.1.17, DialDuo parity): do NOT use STUN for SIP
                    // signalling. PJSIP's default resolves the account's
                    // public (CGNAT) address via STUN and puts it in Via /
                    // Contact; a private 10.x SBC may then fail to route
                    // the 401 back. Rely on Via received/rport +
                    // contactRewrite instead, exactly as DialDuo does.
                    natConfig.sipStunUse = pjsua_stun_use.PJSUA_STUN_USE_DISABLED
                    natConfig.sipOutboundUse = 0
                    natConfig.udpKaIntervalSec = effective.udpKeepAliveIntervalSec
                    natConfig.contactRewriteUse = 1
                    natConfig.contactUseSrcPort = 1
                    natConfig.viaRewriteUse = 1
                    natConfig.sdpNatRewriteUse = 1
                    // FIX (1.1.23): wire the account's ICE/TURN fields,
                    // which were stored but never reached PJSIP.
                    // FIX (1.1.25, M-18): ICE is set explicitly both
                    // ways (the old code only ever set true, so an
                    // account that once enabled ICE could never turn
                    // it off), media STUN follows ICE, and TURN is
                    // validated + given its real connection type.
                    // Naming a TURN server is an explicit opt-in to
                    // relayed media, which in PJSIP requires ICE, so
                    // it implies ICE on. An invalid TURN value disables
                    // TURN honestly (logged) instead of breaking calls.
                    // No credential UI exists, so TURN username/
                    // password stay unset — an authenticated TURN
                    // server will refuse allocation, visibly in logs,
                    // never silently pretend to relay.
                    val turnRaw = acc.turnServer.trim()
                    val turn = if (turnRaw.isBlank()) null else TurnServerPolicy.parse(turnRaw)
                    if (turnRaw.isNotBlank() && turn == null) {
                        SipLogger.log(
                            TAG,
                            "addAccount ${acc.id}: invalid TURN server value; TURN disabled",
                            true
                        )
                    }
                    val iceOn = acc.iceEnabled || turn != null
                    natConfig.iceEnabled = iceOn
                    natConfig.mediaStunUse = if (iceOn) {
                        pjsua_stun_use.PJSUA_STUN_USE_DEFAULT
                    } else {
                        pjsua_stun_use.PJSUA_STUN_USE_DISABLED
                    }
                    if (turn != null) {
                        natConfig.turnEnabled = true
                        natConfig.turnServer = "${turn.host}:${turn.port}"
                        natConfig.turnConnType = when (turn.transport) {
                            "tcp" -> pj_turn_tp_type.PJ_TURN_TP_TCP
                            "tls" -> pj_turn_tp_type.PJ_TURN_TP_TLS
                            else -> pj_turn_tp_type.PJ_TURN_TP_UDP
                        }
                    } else {
                        natConfig.turnEnabled = false
                    }
                } catch (_: Throwable) {}

                val authUser = acc.authUsername.ifBlank { cleanUsername }
                val cred = AuthCredInfo("digest", "*", authUser, 0, password)
                sipConfig.authCreds.add(cred)

                if (proxyUri != null) {
                    sipConfig.proxies.add(proxyUri)
                }

                // Pin the account to its transport (created and
                // verified above, m-10) instead of letting PJSIP pick
                // one (wrong pick = REGISTER out over TCP/TLS to a
                // UDP-only server, i.e. no response at all).
                sipConfig.transportId = tpId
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
                if (proxyUri != null) " via outbound proxy $proxyUri" else "")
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
                var event = regEvents[id]
                // FIX (1.1.23, DialDuo 10a8b87): reconcile with the
                // live native account state before deciding. The last
                // callback can be stale while PJSIP itself already
                // knows the truth (registered, or auth-failed). A
                // reconciled error is stamped like a real onRegState
                // event under the current epoch, so the auth-failed
                // no-auto-retry rule and testRegistration see the same
                // truth. A reconciled "Registered" is NOT stamped:
                // native state alone does not prove the NAT binding is
                // fresh, so a stale event still triggers the existing
                // foreground repair below.
                try {
                    val ai = delegate.info
                    if (ai != null) {
                        val nativeCode = try { ai.regStatus?.swigValue() ?: 0 } catch (_: Throwable) { 0 }
                        val nativeStatus = app.netlify.ringiva.service.RegistrationHealthPolicy
                            .statusForRegistration(ai.regIsActive, nativeCode)
                        if (nativeStatus != "Registered" && nativeStatus != "Registering" &&
                            nativeStatus != event?.status
                        ) {
                            setAccountStatus(id, nativeStatus)
                            recordRegEvent(id, nativeStatus, nativeCode)
                            event = regEvents[id]
                            SipLogger.log(
                                TAG,
                                "Foreground refresh: reconciled account $id to native status $nativeStatus ($nativeCode)",
                                true
                            )
                        }
                    }
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "Foreground refresh: native reconcile failed for account $id: ${e.message}", true)
                }
                if (!app.netlify.ringiva.service.RegistrationHealthPolicy
                        .needsNetworkRecovery(event?.atMs, event?.status, now, isLiveInEngine = true)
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
            // FIX (1.1.25, R-05): guard ringing calls too — the old
            // guard covered only the active call, so a network switch
            // while ringing deleted the account under the INVITE.
            if (_activeCall.value != null || _incomingCall.value != null) {
                SipLogger.log(TAG, "reconnectOnNetworkChange: call live/ringing, using handleIpChange instead of full rebuild", false)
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
            // FIX (1.1.25, R-05): hold the binding until registration
            // answers (recordRegEvent releases it) or a 15 s timeout,
            // instead of unbinding in a finally before the async
            // REGISTER egresses on the new interface.
            val bindGeneration = if (boundToNetwork) {
                processBoundToNetwork = true
                val gen = boundNetworkGeneration.incrementAndGet()
                engineScope.launch {
                    delay(15_000L)
                    releaseProcessNetworkBinding(gen)
                }
                gen
            } else -1
            try {
                transportManager.recreateTransports(ep, appContext) { msg, isErr ->
                    SipLogger.log(TAG, msg, isErr)
                }
                savedConfigs.forEach { config ->
                    try {
                        addAccountOnPjsipThread(config)
                    } catch (e: Throwable) {
                        SipLogger.log(TAG, "Failed to re-add account ${config.id} after network change: ${e.message}", true)
                    }
                }
                if (savedConfigs.isEmpty() && bindGeneration >= 0) {
                    // Nothing will register: do not hold the binding.
                    releaseProcessNetworkBinding(bindGeneration)
                }
            } catch (e: Throwable) {
                SipLogger.log(TAG, "reconnectOnNetworkChange rebuild failed: ${e.message}", true)
                if (bindGeneration >= 0) releaseProcessNetworkBinding(bindGeneration)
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
            // FIX (1.1.25, R-06): a mid-call network switch must
            // re-INVITE with the new contact/SDP — re-registering and
            // rebuilding the local bridge alone left the remote
            // sending RTP to the dead IP (one-way/no audio while the
            // UI showed Connected). Confirmed, non-held calls get a
            // re-INVITE with UPDATE_CONTACT; if the SBC rejects the
            // re-INVITE, an UPDATE is tried; if both fail the call is
            // kept (never torn down) and the failure is logged
            // honestly. Held calls skip: their unhold re-INVITE
            // renegotiates with the then-current address.
            val liveSession = _activeCall.value
            if (liveSession != null && liveSession.state == CallState.CONNECTED &&
                !liveSession.isOnHold
            ) {
                val liveCallId = liveSession.callId.toIntOrNull()
                val liveCall = liveCallId?.let { callMap[it] }
                if (liveCall != null) {
                    val reinvited = try {
                        val prm = CallOpParam(true).apply {
                            opt.flag = pjsua_call_flag.PJSUA_CALL_UPDATE_CONTACT
                                .swigValue().toLong()
                        }
                        liveCall.reinvite(prm)
                        SipLogger.log(TAG, "handleIpChange: re-INVITE sent for callId=$liveCallId", false)
                        true
                    } catch (e: Throwable) {
                        SipLogger.log(TAG, "handleIpChange: re-INVITE failed for callId=$liveCallId: ${e.message}; trying UPDATE", true)
                        false
                    }
                    if (!reinvited) {
                        try {
                            val prm = CallOpParam(true).apply {
                                opt.flag = pjsua_call_flag.PJSUA_CALL_UPDATE_CONTACT
                                    .swigValue().toLong()
                            }
                            liveCall.update(prm)
                            SipLogger.log(TAG, "handleIpChange: UPDATE sent for callId=$liveCallId", false)
                        } catch (e: Throwable) {
                            SipLogger.log(
                                TAG,
                                "handleIpChange: UPDATE also failed for callId=$liveCallId: ${e.message}; " +
                                    "call kept, media may stay one-way until renegotiation",
                                true
                            )
                            lastCallError =
                                "Network changed during the call and the server refused " +
                                    "renegotiation; audio may be one-way."
                        }
                    }
                }
            }
            // Re-establish media for any in-progress call. Final
            // upstream form (FIX 1.1.23): reopen only missing devices,
            // EC applied before bridging, bridge rebuilt — a healthy
            // device is never restarted (restarting tears bridges).
            callMap.keys.toList().forEach { callId ->
                try {
                    reopenAndBridgeCallAudio(callId, "ip-change")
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
     * Capture device media, or null when the capture device is not
     * open (FIX 1.1.23, DialDuo f69d4fc safe accessors). The raw
     * getter can throw or hand back a media with an invalid port when
     * no device is open; both mean "missing".
     */
    private fun safeCaptureDevMedia(adm: AudDevManager): AudioMedia? = try {
        adm.captureDevMedia?.takeIf { it.portId >= 0 }
    } catch (_: Throwable) {
        null
    }

    /** Playback twin of [safeCaptureDevMedia]. */
    private fun safePlaybackDevMedia(adm: AudDevManager): AudioMedia? = try {
        adm.playbackDevMedia?.takeIf { it.portId >= 0 }
    } catch (_: Throwable) {
        null
    }

    /**
     * Reopens the sound device ONLY if capture or playback media is
     * missing, applies the EC preference before bridging, then
     * rebuilds the call audio bridge (FIX 1.1.23 — DialDuo 64434ec in
     * its final f69d4fc form, with Ringiva's EC policy: the guarded
     * [applyEchoCancellationLocked], never a hardcoded setEcOptions).
     *
     * The old code restarted the device unconditionally on IP change
     * and re-applied EC after bridging on every call — restarting
     * tears down startTransmit bridges and disturbs the TX path. A
     * healthy live stream is now never restarted.
     *
     * Audio focus is requested outside [pjsipLock] (it can block on
     * some OEMs); DTMF flush runs after the lock. Safe to call from
     * any thread (posts to the PJSIP thread). Callers: call CONFIRMED,
     * un-hold, IP change, route change.
     */
    fun reopenAndBridgeCallAudio(callId: Int, reason: String) {
        try {
            audioRouter?.requestAudioFocus()
        } catch (_: Throwable) {}
        runOnPjsipThread {
            registerCurrentThreadEx()
            synchronized(pjsipLock) {
                try {
                    val adm = endpoint?.audDevManager() ?: return@runOnPjsipThread
                    val hasCapture = safeCaptureDevMedia(adm) != null
                    val hasPlayback = safePlaybackDevMedia(adm) != null
                    if (AudioReopenPolicy.shouldRestartAudioDevices(hasCapture, hasPlayback)) {
                        SipLogger.log(
                            TAG,
                            "reopenAndBridgeCallAudio($reason): reopening missing device(s) " +
                                "capture=${!hasCapture} playback=${!hasPlayback}",
                            false
                        )
                        if (!hasCapture) {
                            try { adm.setCaptureDev(-1) } catch (e: Throwable) {
                                SipLogger.log(TAG, "setCaptureDev failed: ${e.message}", true)
                            }
                        }
                        if (!hasPlayback) {
                            try { adm.setPlaybackDev(-1) } catch (e: Throwable) {
                                SipLogger.log(TAG, "setPlaybackDev failed: ${e.message}", true)
                            }
                        }
                        // A reopened device needs the EC state re-applied
                        // before bridging (forget the last-applied tail
                        // so the guard compares against reality).
                        lastAppliedEcTailMs = null
                    }
                    // EC before bridge, once, guarded: a no-op (no device
                    // restart) when the tail already matches.
                    applyEchoCancellationLocked()
                    rebuildBridgeLocked(callId)
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "reopenAndBridgeCallAudio($reason) failed for callId=$callId: ${e.message}", true)
                }
            }
            // Media is ACTIVE again — flush any DTMF keyed while the
            // path was down (after the lock, DialDuo 64434ec).
            SipAudioController.flushPendingDtmf()
        }
    }

    /**
     * Rebuilds the bidirectional bridge (device -> call, call ->
     * device) for an active call, re-applies gains (mute-aware) and
     * re-attaches the recorder if active. Must run on the PJSIP
     * thread under [pjsipLock].
     */
    private fun rebuildBridgeLocked(callId: Int) {
        val call = callMap[callId] ?: return
        val ci = call.info
        val adm = endpoint?.audDevManager() ?: return
        val captureMedia = safeCaptureDevMedia(adm) ?: return
        val playbackMedia = safePlaybackDevMedia(adm) ?: return
        for (i in 0 until ci.media.size.toInt()) {
            val mi = ci.media.get(i)
            if (mi.type != pjmedia_type.PJMEDIA_TYPE_AUDIO) continue
            if (mi.status != pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE) continue
            // Null-safe typecast (FIX 1.1.23).
            val aud = AudioMedia.typecastFromMedia(call.getMedia(mi.index.toLong()))
                ?: continue
            // Correct PJSIP directions: RX = call media ->
            // playback (speaker); TX = capture (mic) -> call.
            aud.startTransmit(playbackMedia)
            captureMedia.startTransmit(aud)
            // Re-apply gains, mute-aware (FIX 1.1.24): on the call
            // port adjustRxLevel = mic -> remote (0 while muted, so
            // mute survives route switch / unhold rebuilds) and
            // adjustTxLevel = remote -> us (listening level). The old
            // mapping was swapped — see CallAudioLevelPolicy.
            val session = _activeCall.value
            aud.adjustRxLevel(
                CallAudioLevelPolicy.micToRemoteLevel(
                    session?.isMuted == true,
                    SipAudioController.MIC_GAIN_REAL
                )
            )
            aud.adjustTxLevel(
                CallAudioLevelPolicy.remoteToUsLevel(
                    SipAudioController.callVolumeToPjsipLevel(SipAudioController.DEFAULT_RX_VOLUME)
                )
            )
            // Recording: bridge both directions into the
            // recorder again if it is active.
            if (RecordingManager.isRecordingActive()) {
                RecordingManager.attachCallAudio(aud, captureMedia)
            }
            SipLogger.log(TAG, "rebuildBridgeLocked: re-established audio path for callId=$callId stream=$i", false)
        }
    }

    /**
     * Re-establishes the bidirectional audio path for an active call.
     * Kept for existing callers; delegates to
     * [reopenAndBridgeCallAudio] (final upstream form, FIX 1.1.23).
     * Safe to call from any thread.
     */
    fun reconnectAudioPathForCall(callId: Int) {
        reopenAndBridgeCallAudio(callId, "reconnect")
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

        // FIX (1.1.25, R-04): dialling during a live/ringing call
        // orphaned the first call exactly like a second INVITE did.
        if (!CallBusyPolicy.canStartOutgoing(
                _activeCall.value?.callId, _incomingCall.value?.callId
            )
        ) {
            SipLogger.log(TAG, "[OUTGOING-CALL-FLOW] Refused: another call is in progress", true)
            lastCallError = "Another call is in progress. End it before dialling."
            return false
        }
        // Buffered DTMF belongs to the previous call, never this one.
        SipAudioController.clearPendingDtmf()

        // FIX (1.1.25, M-22): default-account-first fallback. The
        // Telecom path passes no account, so the old
        // ConcurrentHashMap-first pick could send a system-dialer
        // call out on the wrong account/number.
        val chosenAcc = account ?: run {
            val choiceId = OutgoingAccountPolicy.chooseId(
                explicitId = null,
                choices = accountConfigs.values.map {
                    OutgoingAccountChoice(it.id, it.isDefault, it.isEnabled)
                }
            )
            choiceId?.let { accountConfigs[it] }
        } ?: run {
            SipLogger.log(TAG, "[OUTGOING-CALL-FLOW-ERR] Cannot place call: No SIP account configured in accountConfigs. Total: ${accountConfigs.size}", true)
            lastCallError = "No SIP account found. Please configure your SIP account in Settings -> SIP Accounts."
            return false
        }
        SipLogger.log(TAG, "[OUTGOING-CALL-FLOW][Step 2/6] Selected account: id=${chosenAcc.id}, name='${chosenAcc.accountName}', server='${chosenAcc.sipServer}'")

        // Determine destination SIP URI via the pure SipDialPolicy
        // (FIX 1.1.23, DialDuo d1d539e): whitespace + control chars
        // stripped (history stores display-formatted numbers like
        // "+91 97756 63225"), explicit URI passthrough, plain numbers
        // addressed to the single-resolver registrar host (FIX 1.1.17).
        // FIX (1.1.25, M-22): plain numbers are addressed to the
        // account's SIP domain when present (registrar host is only
        // the fallback), matching the idUri domain.
        val dialHost = SipRegistrar.cleanHost(chosenAcc.sipDomain)
            .ifBlank { SipRegistrar.resolveRegistrarHost(chosenAcc) }
        val destinationUri = SipDialPolicy.formatDialUri(dest, dialHost)
        if (!SipDialPolicy.hasDialableUserPart(destinationUri)) {
            SipLogger.log(TAG, "[OUTGOING-CALL-FLOW-ERR] Destination has no dialable user part: '$destinationUri'", true)
            lastCallError = "Please enter a valid phone number or SIP URI."
            return false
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
        // FIX (1.1.25, R-04): never overwrite a live active session
        // by answering (second calls are busy-rejected at INVITE
        // time; this is defence in depth).
        val active = _activeCall.value
        if (active != null && active.callId != incoming.callId) {
            SipLogger.log(TAG, "answerIncomingCall refused: call ${active.callId} already active", true)
            lastCallError = "Another call is in progress."
            return
        }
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
        // FIX (1.1.25, m-10): reject only the current ringing
        // session. The lastActiveSessionForHistory fallback could
        // write a Rejected record for a stale prior call.
        val incoming = _incomingCall.value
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

    /**
     * Absolute mute set (FIX 1.1.25, R-02): system/Bluetooth/car
     * mute and the in-app button all land here with a desired state,
     * never a toggle that can invert against another surface.
     */
    fun setMuteAbsolute(muted: Boolean) {
        updateActiveCallSession { it.copy(isMuted = muted) }
        // A system/BT mute tapped while still ringing must survive
        // the answer (the connected session is copied from the
        // incoming one).
        _incomingCall.update { current -> current?.copy(isMuted = muted) }
        SipAudioController.setMute(muted)
    }

    fun toggleMute(): Boolean {
        val newMute = !(_activeCall.value?.isMuted ?: false)
        // Optimistic UI: show the new state on this tap, immediately.
        // The engine confirms it below, and SipAudioController
        // reverts this if the engine call fails.
        setMuteAbsolute(newMute)
        return newMute
    }

    /** Returns the ACHIEVED speaker state (M-19), not the request. */
    fun toggleSpeaker(): Boolean {
        val current = _activeCall.value?.isSpeakerOn ?: false
        val newSpeaker = !current
        val ok = audioRouter?.routeAudioToSpeaker(newSpeaker) ?: false
        return if (ok) newSpeaker else current
    }

    /** Absolute hold set (FIX 1.1.25, M-20) — Telecom onHold/onUnhold
     *  and the in-app button share this; neither toggles. */
    fun setHoldAbsolute(hold: Boolean) {
        updateActiveCallSession { it.copy(isOnHold = hold) }
        SipAudioController.setHold(hold)
    }

    fun toggleHold(): Boolean {
        val newHold = !(_activeCall.value?.isOnHold ?: false)
        setHoldAbsolute(newHold)
        return newHold
    }

    /** Returns the ACHIEVED Bluetooth state (M-19), not the request. */
    fun toggleBluetooth(): Boolean {
        val current = _activeCall.value?.isBluetoothOn ?: false
        val newBt = !current
        val ok = if (newBt) {
            audioRouter?.routeAudioToBluetooth() ?: false
        } else {
            audioRouter?.routeAudioToEarpiece() ?: false
        }
        return if (ok) newBt else current
    }

    fun sendDtmf(digit: Char) {
        SipAudioController.dialDtmf(digit.toString())
    }

    /**
     * Blind transfer (FIX 1.1.25, M-17). The target is built through
     * the same dial policy as outgoing calls (bare number gets the
     * account domain; sip:/sips:/user@host pass through correctly —
     * the old builder made `sip:sips:...` and domain-less targets).
     * Returns true when the REFER was SENT; the real outcome arrives
     * in [onTransferStatus] — sending is never reported as completed.
     *
     * Attended transfer needs a second established call leg for
     * xferReplaces; Ringiva's single-call UI (and the R-04 busy
     * guard) means that leg cannot exist, so an attended request
     * fails honestly instead of silently doing a blind transfer.
     * The dialog's Attended switch is UI-owned and must be removed
     * or disabled there (reported to the parent).
     */
    fun transferCall(targetUri: String, isAttended: Boolean = false): Boolean {
        val session = _activeCall.value ?: run {
            lastCallError = "No active call to transfer."
            SipLogger.log(TAG, "transferCall failed: no active call", true)
            return false
        }
        val callIdInt = session.callId.toIntOrNull() ?: run {
            lastCallError = "No active call to transfer."
            return false
        }
        if (isAttended) {
            lastCallError =
                "Attended transfer is not available. Use blind transfer."
            SipLogger.log(TAG, "transferCall: attended requested but no second call leg exists", true)
            return false
        }
        val dest = targetUri.trim()
        if (dest.isBlank()) {
            lastCallError = "Enter a transfer target."
            return false
        }
        val account = accountConfigs.values.firstOrNull {
            it.accountName == session.accountName
        } ?: accountConfigs.values.firstOrNull { it.isDefault }
            ?: accountConfigs.values.firstOrNull()
        val dialHost = account?.let {
            SipRegistrar.cleanHost(it.sipDomain)
                .ifBlank { SipRegistrar.resolveRegistrarHost(it) }
        } ?: ""
        val target = SipDialPolicy.formatDialUri(dest, dialHost)
        if (!SipDialPolicy.hasDialableUserPart(target)) {
            lastCallError = "Enter a valid transfer target."
            SipLogger.log(TAG, "transferCall failed: undialable target '$target'", true)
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
                call.xfer(target, prm)
                updateActiveCallSession { it.copy(state = CallState.TRANSFERRING) }
                SipLogger.log(TAG, "Transfer REFER sent to $target (outcome via onCallTransferStatus)")
                true
            } catch (e: Throwable) {
                lastCallError = "Call transfer failed: ${e.message ?: "Unknown error"}"
                SipLogger.log(TAG, "transferCall error: ${e.message}", true)
                false
            }
        } ?: false
    }

    /**
     * Real transfer outcome from REFER NOTIFYs (M-17), forwarded by
     * SipCallDelegate.onCallTransferStatus. 2xx = transferred (the
     * call disconnects next); failure returns the session to
     * CONNECTED with an honest error instead of a fake success.
     */
    internal fun onTransferStatus(callId: Int, code: Int, reason: String, finalNotify: Boolean) {
        val session = _activeCall.value ?: return
        if (session.callId.toIntOrNull() != callId) return
        when {
            code in 200..299 -> {
                SipLogger.log(TAG, "Transfer succeeded for callId=$callId ($code $reason)", false)
                lastCallError = null
            }
            code >= 300 -> {
                SipLogger.log(TAG, "Transfer failed for callId=$callId ($code $reason)", true)
                lastCallError = "Call transfer failed ($code${if (reason.isNotBlank()) " $reason" else ""})."
                updateActiveCallSession { it.copy(state = CallState.CONNECTED) }
            }
            else -> {
                // 1xx: still trying; stay TRANSFERRING.
                SipLogger.log(TAG, "Transfer in progress for callId=$callId ($code $reason)", false)
            }
        }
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
        // FIX (1.1.23, DialDuo 5b41acd principle): atomic update — the
        // old read-modify-write could lose a concurrent update from
        // another thread (PJSIP callbacks vs UI actions).
        _activeCall.update { current -> current?.let(block) }
    }

    internal fun setIncomingCallSession(session: ActiveCallSession?) {
        _incomingCall.value = session
        if (session != null) {
            lastActiveSessionForHistory = session
            // FIX (1.1.25, M-12): a DND-silenced call must not wake
            // the screen. The delegate already skips its acquire for
            // silenced calls, but this unconditional acquire undid
            // it — FULL_WAKE_LOCK + ACQUIRE_CAUSES_WAKEUP lit the
            // display, the exact opposite of DND.
            if (!session.isDndSilenced) {
                acquireIncomingWakeLock()
            }
        }
    }

    internal fun setAccountStatus(accountId: Long, status: String) {
        // Atomic (see updateActiveCallSession).
        _accountStatuses.update { it + (accountId to status) }
    }

    internal fun onCallDisconnectedInternal(callId: Int, statusCode: Int, reasonMsg: String) {
        stopCallTimer()
        // Next call starts from the default route again (FIX 1.1.23).
        preferredAudioRoute = null
        SipAudioController.clearPendingDtmf(callId)
        releaseIncomingWakeLock()
        if (::appContext.isInitialized && RecordingManager.isRecordingActive()) {
            RecordingManager.stopRecording(appContext)
        }
        // Delayed + guarded reset (FIX 1.1.23): 486/487 get a longer
        // delay so the busy tone is not cut off.
        audioRouter?.restoreAudio(statusCode)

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
     * [Endpoint.codecEnum], applies an explicit priority to EVERY
     * reported codec via [Endpoint.codecSetPriority] (see
     * [CodecRegistry.enginePriority]; 0 = disabled), and returns the
     * applied list of codecs that have registry metadata (what the
     * Settings screen shows). Returns null when the endpoint is not
     * running. A metadata codec whose priority cannot be applied is
     * left out of the returned list (its toggle disappears) and the
     * failure is logged.
     */
    fun getEngineCodecs(): List<SipCodec>? {
        return runOnPjsipThreadAndWait<List<SipCodec>?> {
            registerCurrentThreadEx()
            val ep = endpoint ?: return@runOnPjsipThreadAndWait null
            val disabled = try {
                app.netlify.ringiva.data.preferences.RingivaPreferences.getInstance(appContext).getDisabledCodecIds()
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
            // FIX (1.1.23): explicit priority for EVERY reported codec.
            // Codecs without registry metadata (Speex, G7221, L16,
            // telephone-event) used to be left at the engine-default
            // priority; now telephone-event is enabled for DTMF and the
            // rest are explicitly disabled. They still get no Settings
            // toggle (not in the returned list) — UI unchanged.
            val pairs = mutableListOf<Pair<SipCodec, String>>()
            for (engineId in reported) {
                val meta = CodecRegistry.metadataForEngineCodec(engineId)
                val baseId = CodecRegistry.engineCodecBaseId(engineId)
                val userDisabled = meta != null && disabled.contains(meta.id)
                val priority = CodecRegistry.enginePriority(baseId, userDisabled)
                try {
                    ep.codecSetPriority(engineId, priority)
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "codecSetPriority failed for $engineId: ${e.message}" +
                        if (meta != null) "; removing its toggle" else "", true)
                    continue
                }
                if (meta != null) {
                    pairs.add(meta to engineId)
                }
            }
            val out = pairs
                .sortedBy { (meta, _) -> meta.priority }
                .map { (meta, _) -> meta.copy(isEnabled = !disabled.contains(meta.id)) }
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
     * The user's echo-cancellation preference (default ON since 1.1.24,
     * route-aware tail). Read from SharedPreferences; true when the
     * engine has never been configured.
     */
    fun isEchoCancellationEnabled(): Boolean = try {
        app.netlify.ringiva.data.preferences.RingivaPreferences.getInstance(appContext).isEchoCancellationEnabled()
    } catch (_: Throwable) {
        true
    }

    /**
     * Applies the user's AEC preference to the running engine via
     * AudDevManager.setEcOptions(tail, options). Runs on the PJSIP thread.
     * Only calls setEcOptions when the desired tail differs from the
     * device's ACTUAL current tail (adm.ecTail, DialDuo's Dec 16 guard)
     * — setEcOptions restarts the sound device, so calling it when the
     * state already matches would restart the device for nothing (the
     * old code did that once per call). Callers: setEchoCancellation
     * (preference change), SipCallDelegate.onCallMediaState (before
     * bridging, so a needed restart cannot tear live bridges),
     * handleIpChangeLocked (before re-bridging).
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
        // Route-aware tail (FIX 1.1.24): full 200 ms only on the
        // loudspeaker, gentle 80 ms elsewhere, 0 when the toggle is
        // off. preferredAudioRoute is the reliable route source
        // (currentAudioRouteName reports Bluetooth if any SCO device
        // merely exists).
        val tail = app.netlify.ringiva.data.preferences.EchoCancellationPolicy
            .desiredTailMs(enabled, preferredAudioRoute)
        try {
            val adm = endpoint?.audDevManager() ?: return
            // FIX (1.1.23): compare against the device's ACTUAL tail.
            // When it already matches, setEcOptions is never called and
            // the sound device is never restarted for EC. Falls back to
            // the last-applied value if the readback fails.
            val currentTail = try { adm.ecTail } catch (_: Throwable) { lastAppliedEcTailMs }
            if (!app.netlify.ringiva.data.preferences.EchoCancellationPolicy
                    .shouldApply(tail, currentTail)
            ) {
                lastAppliedEcTailMs = tail
                return
            }
            adm.setEcOptions(tail, 0)
            lastAppliedEcTailMs = tail
            SipLogger.log(
                TAG,
                if (enabled) "Echo cancellation enabled (Speex AEC, ${tail}ms tail, route=$preferredAudioRoute)"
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
            app.netlify.ringiva.data.preferences.RingivaPreferences.getInstance(appContext)
                .setEchoCancellationEnabled(enabled)
        } catch (_: Throwable) {}
        applyEchoCancellation()
    }
}
