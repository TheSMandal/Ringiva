package app.netlify.ringiva

/**
 * Centralized developer and brand configuration for Ringiva.
 * As per master specification:
 * Developer: Samim Mandal
 * Handle: @thesamimmandal
 * Email: hello.ringiva@gmail.com
 * Brand: Ringiva
 */
object DeveloperConfig {
    const val APP_NAME = "Ringiva"
    const val APP_TAGLINE = "Premium SIP & VoIP Client"
    // NOTE: no hardcoded APP_VERSION / BUILD_NUMBER here — About reads the
    // real values from BuildConfig.VERSION_NAME / VERSION_CODE so the
    // displayed version can never drift from the gradle version again.
    const val SIP_ENGINE_NAME = "Ringiva Core SIP Engine (RFC 3261 / RFC 2617)"

    const val DEVELOPER_NAME = "Samim Mandal"
    const val DEVELOPER_HANDLE = "@TheSamimMandal"
    const val DEVELOPER_EMAIL = "hello.ringiva@gmail.com"
    const val DEVELOPER_EMAIL_MAILTO = "mailto:hello.ringiva@gmail.com"
    const val COPYRIGHT = "© Samim Mandal"

    const val FACEBOOK_URL = "https://www.facebook.com/TheSamimMandal"
    const val INSTAGRAM_URL = "https://www.instagram.com/TheSamimMandal"
    const val TWITTER_X_URL = "https://x.com/TheSamimMandal"
    const val THREADS_URL = "https://www.threads.net/@TheSamimMandal"
    const val GITHUB_URL = "https://github.com/TheSamimMandal"
    const val GITHUB2_URL = "https://github.com/Thesmandal"

    const val APP_DESCRIPTION =
        "Ringiva is a professional, high-performance SIP/VoIP calling application " +
        "engineered by Samim Mandal. Built for seamless audio clarity, advanced caller ID, " +
        "customizable dialer aesthetics, encrypted multi-account registration, and " +
        "reliable background call connectivity."
}
