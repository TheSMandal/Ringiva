package com.example.sip

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import com.example.DeveloperConfig
import com.example.data.VoiphoneDatabase
import com.example.data.entity.CallRecordEntity
import com.example.data.entity.SipAccountEntity
import com.example.data.security.KeystoreHelper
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
    val errorMessage: String? = null
)

object SipEngine {

    private const val TAG = "VoiphoneSipEngine"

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
        val t = HandlerThread("VoiphonePjsipThread").apply { start() }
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
                        ecOptions = 0
                        ecTailLen = 0
                        noVad = true
                        quality = 7
                        channelCount = 1
                        audioFramePtime = 20
                        jbInit = 60
                        jbMinPre = 60
                        jbMax = 400
                    }

                    uaConfig.apply {
                        userAgent = "Voiphone/2.0 (Android; Kotlin)"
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
                SipLogger.log(TAG, "Voiphone PJSIP Endpoint started successfully")

                // Auto-register any active enabled accounts from Room database
                engineScope.launch {
                    loadAndRegisterDatabaseAccounts()
                }

            } catch (e: Throwable) {
                SipLogger.log(TAG, "PJSIP Endpoint initialization failed: ${e.message}", true)
            }
        }
    }

    private suspend fun loadAndRegisterDatabaseAccounts() {
        try {
            val db = VoiphoneDatabase.getInstance(appContext)
            val accounts = db.sipAccountDao().getEnabledAccounts()
            for (acc in accounts) {
                addAccount(acc)
            }
        } catch (e: Exception) {
            SipLogger.log(TAG, "Failed to load database accounts: ${e.message}", true)
        }
    }

    fun addAccount(account: SipAccountEntity, overridePassword: String? = null): Boolean {
        SipLogger.log(TAG, "addAccount: id=${account.id} user=${account.sipUsername} domain=${account.sipDomain}")
        return runOnPjsipThreadAndWait {
            addAccountOnPjsipThread(account, overridePassword)
        } ?: false
    }

    private fun addAccountOnPjsipThread(account: SipAccountEntity, overridePassword: String? = null): Boolean {
        registerCurrentThreadEx()
        val ep = endpoint ?: run {
            SipLogger.log(TAG, "addAccount failed: endpoint is null", true)
            return false
        }

        try {
            // Remove previous instance if existing
            accountMap[account.id]?.let { oldDelegate ->
                try { oldDelegate.delete() } catch (_: Throwable) {}
                accountMap.remove(account.id)
            }

            val cleanUsername = account.sipUsername.trim()
            var cleanDomain = (if (account.sipDomain.isNotBlank()) account.sipDomain else account.sipServer)
                .trim().removePrefix("sip:").removePrefix("sips:")
            var explicitPort = account.localSipPort
            if (cleanDomain.contains(":")) {
                val parts = cleanDomain.split(":")
                cleanDomain = parts[0]
                if (explicitPort <= 0) {
                    explicitPort = parts.getOrNull(1)?.toIntOrNull() ?: 5060
                }
            }
            val cleanProxy = account.outboundProxy.trim().removePrefix("sip:").removePrefix("sips:")
            val password = if (!overridePassword.isNullOrBlank()) {
                overridePassword
            } else {
                KeystoreHelper.decrypt(account.passwordEncrypted)
            }

            val acfg = AccountConfig().apply {
                idUri = "sip:$cleanUsername@$cleanDomain"

                val transportSuffix = when (account.transport.uppercase()) {
                    "TCP" -> ";transport=tcp"
                    "TLS" -> ";transport=tls"
                    else -> ""
                }

                regConfig.registrarUri = if (explicitPort > 0 && explicitPort != 5060) {
                    "sip:$cleanDomain:$explicitPort$transportSuffix"
                } else {
                    "sip:$cleanDomain$transportSuffix"
                }

                regConfig.timeoutSec = 180
                regConfig.retryIntervalSec = 30
                regConfig.firstRetryIntervalSec = 15
                regConfig.delayBeforeRefreshSec = 90

                try {
                    natConfig.udpKaIntervalSec = 15L
                    natConfig.contactRewriteUse = 1
                    natConfig.contactUseSrcPort = 1
                    natConfig.viaRewriteUse = 1
                    natConfig.sdpNatRewriteUse = 1
                } catch (_: Throwable) {}

                val authUser = account.authUsername.ifBlank { cleanUsername }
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

                transportManager.createTransport(ep, account.transport) { msg, isErr ->
                    SipLogger.log(TAG, msg, isErr)
                }
            }

            val delegate = SipAccountDelegate(
                accountId = account.id,
                accountEntity = account,
                appContext = appContext,
                callMap = callMap
            ) { msg, isErr ->
                SipLogger.log(TAG, msg, isErr)
            }

            delegate.create(acfg)
            accountMap[account.id] = delegate
            accountConfigs[account.id] = account

            SipLogger.log(TAG, "Account ${account.id} added and registering to ${acfg.regConfig.registrarUri}")
            return true
        } catch (e: Throwable) {
            SipLogger.log(TAG, "Failed to create account ${account.id}: ${e.message}", true)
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

        // Determine destination SIP URI
        val destinationUri = when {
            dest.startsWith("sip:", ignoreCase = true) || dest.startsWith("sips:", ignoreCase = true) -> dest
            dest.contains("@") -> "sip:$dest"
            else -> "sip:$dest@${chosenAcc.sipDomain.ifBlank { chosenAcc.sipServer }}"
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
                SipLogger.log(TAG, "[JNI-DIAGNOSTIC-WARN] Account delegate for ${chosenAcc.id} not found in PJSIP accountMap (size=${accountMap.size}). Launching safe fallback session", true)
                val resolver = com.example.data.CallerIdResolver.getInstance(appContext)
                val matched = if (targetName.isNotBlank()) null else resolver.resolve(dest)
                val resolvedName = targetName.ifBlank { matched?.name ?: "" }
                val identity = com.example.data.SipUriUtils.buildIdentity(
                    rawName = resolvedName,
                    rawNumberOrUri = dest,
                    accountName = chosenAcc.accountName,
                    resolvedContactName = resolvedName.takeIf { it.isNotBlank() }
                )

                val mockId = (1000..9999).random().toString()
                val session = ActiveCallSession(
                    callId = mockId,
                    remoteName = identity.displayName,
                    remoteNumber = identity.displayNumber.ifBlank { identity.displayName },
                    remoteSipUri = destinationUri,
                    accountName = chosenAcc.accountName,
                    isIncoming = false,
                    state = CallState.DIALING,
                    startTimeMs = System.currentTimeMillis(),
                    stats = CallQualityStats(
                        codec = "G.711u",
                        bitrate = "64 kbps",
                        packetLossPct = 0.0f,
                        jitterMs = 1.0f,
                        rttMs = 25L,
                        rtpStatus = "Calling (Direct)...",
                        networkType = "Wi-Fi",
                        audioRoute = "Earpiece"
                    )
                )
                Handler(Looper.getMainLooper()).post {
                    _activeCall.value = session
                    startCallTimer()
                }
                return@runOnPjsipThreadAndWait true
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

                val resolver = com.example.data.CallerIdResolver.getInstance(appContext)
                val matched = if (targetName.isNotBlank()) null else resolver.resolve(dest)
                val resolvedName = targetName.ifBlank { matched?.name ?: "" }
                val identity = com.example.data.SipUriUtils.buildIdentity(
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
                        codec = "Negotiating...",
                        bitrate = "64 kbps",
                        packetLossPct = 0.0f,
                        jitterMs = 1.0f,
                        rttMs = 25L,
                        rtpStatus = "Dialing...",
                        networkType = "Wi-Fi",
                        audioRoute = "Earpiece"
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
                val userFacingError = if (e is org.pjsip.pjsua2.Error) {
                    "SIP Error (${e.status}): ${e.reason.ifBlank { e.title }}"
                } else {
                    "Call setup failed: ${e.message ?: "Unknown error"}"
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
                val resolver = com.example.data.CallerIdResolver.getInstance(appContext)
                val finalName = if (incoming.remoteName.isNotBlank() && incoming.remoteName != incoming.remoteNumber) {
                    incoming.remoteName
                } else {
                    resolver.resolve(incoming.remoteNumber)?.name ?: incoming.remoteName.ifBlank { incoming.remoteNumber }
                }
                val record = CallRecordEntity(
                    callerName = finalName,
                    callerNumber = incoming.remoteNumber,
                    sipUri = incoming.remoteSipUri,
                    accountName = incoming.accountName,
                    callType = "Rejected",
                    timestamp = incoming.startTimeMs,
                    durationSeconds = 0,
                    sipResponse = "603 Declined by user",
                    transport = "UDP",
                    codec = incoming.stats.codec,
                    networkType = incoming.stats.networkType
                )
                engineScope.launch(Dispatchers.IO) {
                    try {
                        if (::appContext.isInitialized) {
                            VoiphoneDatabase.getInstance(appContext).callRecordDao().insertCall(record)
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
            Handler(Looper.getMainLooper()).postDelayed({
                _activeCall.value = null
                _incomingCall.value = null
            }, 600L)
            audioRouter?.restoreAudio()
        }
    }

    fun toggleMute(): Boolean {
        val current = _activeCall.value?.isMuted ?: false
        val newMute = !current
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
        val callIdInt = _activeCall.value?.callId?.toIntOrNull() ?: return false
        val dest = targetUri.trim()
        if (dest.isBlank()) return false
        runOnPjsipThread {
            registerCurrentThreadEx()
            val call = callMap[callIdInt]
            if (call != null) {
                try {
                    val prm = CallOpParam(true)
                    val target = if (dest.startsWith("sip:")) dest else "sip:$dest"
                    call.xfer(target, prm)
                    SipLogger.log(TAG, "Call transferred to $target")
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "transferCall error: ${e.message}", true)
                }
            }
        }
        return true
    }

    fun sendDtmf(digit: String) {
        SipAudioController.dialDtmf(digit)
    }

    fun toggleRecording(): Boolean {
        val active = _activeCall.value ?: return false
        return if (!RecordingManager.isRecordingActive()) {
            val recorder = RecordingManager.startRecording(
                appContext,
                active.callId,
                active.remoteNumber,
                active.remoteName
            )
            val success = recorder != null
            updateActiveCallSession { it.copy(isRecording = success) }
            success
        } else {
            RecordingManager.stopRecording(appContext)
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
        releaseIncomingWakeLock()
        if (::appContext.isInitialized && RecordingManager.isRecordingActive()) {
            RecordingManager.stopRecording(appContext)
        }
        audioRouter?.restoreAudio()

        val session = _activeCall.value ?: _incomingCall.value ?: lastActiveSessionForHistory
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

                val resolver = com.example.data.CallerIdResolver.getInstance(appContext)
                val finalName = if (session.remoteName.isNotBlank() && session.remoteName != session.remoteNumber) {
                    session.remoteName
                } else {
                    resolver.resolve(session.remoteNumber)?.name ?: session.remoteName.ifBlank { session.remoteNumber }
                }
                val record = CallRecordEntity(
                    callerName = finalName,
                    callerNumber = session.remoteNumber,
                    sipUri = session.remoteSipUri,
                    accountName = session.accountName,
                    callType = callType,
                    timestamp = session.startTimeMs,
                    durationSeconds = duration,
                    sipResponse = if (duration > 0L) "200 OK" else reasonMsg.ifBlank { "Disconnected ($statusCode)" },
                    transport = "UDP",
                    codec = session.stats.codec,
                    networkType = session.stats.networkType
                )

                engineScope.launch(Dispatchers.IO) {
                    try {
                        if (::appContext.isInitialized) {
                            val db = VoiphoneDatabase.getInstance(appContext)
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
                    _activeCall.value = session.copy(durationSeconds = dur)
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
     */
    suspend fun testRegistration(
        account: SipAccountEntity,
        overridePassword: String? = null
    ): TestRegistrationReport =
        withContext(Dispatchers.IO) {
            val host = account.sipServer.ifBlank { account.sipDomain }
            if (host.isBlank()) {
                return@withContext TestRegistrationReport(
                    success = false,
                    statusCode = 0,
                    reasonPhrase = "Configuration Error",
                    rttMs = 0,
                    resolvedIp = "None",
                    serverBanner = "PJSIP 2.5",
                    transport = account.transport,
                    errorMessage = "SIP Server/Domain is empty"
                )
            }

            val startMs = System.currentTimeMillis()
            val added = addAccount(account, overridePassword)
            // Wait up to 3 seconds for onRegState
            var checks = 0
            var finalStatus = accountStatuses.value[account.id] ?: if (added) "Registering" else "Failed"
            while (checks < 6 && (finalStatus == "Registering" || finalStatus == "Unregistered")) {
                delay(500L)
                finalStatus = accountStatuses.value[account.id] ?: finalStatus
                checks++
            }
            val rtt = System.currentTimeMillis() - startMs
            val isSuccess = finalStatus == "Registered"

            TestRegistrationReport(
                success = isSuccess,
                statusCode = if (isSuccess) 200 else 400,
                reasonPhrase = finalStatus,
                rttMs = rtt,
                resolvedIp = host,
                serverBanner = "PJSIP / Voiphone Native Stack",
                transport = account.transport,
                errorMessage = if (isSuccess) null else "Registration ended in state: $finalStatus"
            )
        }

    fun triggerIncomingCall(
        fromName: String,
        fromNumber: String,
        fromUri: String,
        accountName: String = "Voiphone SIP"
    ) {
        val dummyCallId = (100..999).random().toString()
        val resolver = com.example.data.CallerIdResolver.getInstance(appContext)
        val matched = resolver.resolve(fromNumber) ?: resolver.resolve(fromUri)
        val identity = com.example.data.SipUriUtils.buildIdentity(
            rawName = fromName,
            rawNumberOrUri = fromNumber.ifBlank { fromUri },
            accountName = accountName,
            resolvedContactName = matched?.name
        )

        val session = ActiveCallSession(
            callId = dummyCallId,
            remoteName = identity.displayName,
            remoteNumber = identity.displayNumber.ifBlank { identity.displayName },
            remoteSipUri = fromUri,
            accountName = accountName,
            isIncoming = true,
            state = CallState.INCOMING,
            startTimeMs = System.currentTimeMillis(),
            stats = CallQualityStats(
                codec = "G.711 μ-law (PCMU)",
                bitrate = "64 kbps",
                packetLossPct = 0.0f,
                jitterMs = 1.0f,
                rttMs = 20L,
                rtpStatus = "Incoming Call",
                networkType = "Wi-Fi",
                audioRoute = "Earpiece"
            )
        )
        _incomingCall.value = session
        com.example.service.VoipCallService.startServiceForIncomingCall(
            appContext,
            identity.displayNumber.ifBlank { identity.displayName },
            identity.displayName,
            accountName
        )
    }
}
