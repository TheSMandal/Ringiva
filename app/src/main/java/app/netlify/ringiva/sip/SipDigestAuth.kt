package app.netlify.ringiva.sip

import java.security.MessageDigest

/**
 * Standard RFC 2617 & RFC 3261 HTTP Digest Authentication algorithm.
 * Used for authenticating SIP REGISTER and INVITE challenges.
 */
object SipDigestAuth {

    fun parseAuthChallenge(headerValue: String): Map<String, String> {
        val params = mutableMapOf<String, String>()
        val cleaned = if (headerValue.startsWith("Digest ", ignoreCase = true)) {
            headerValue.substring(7).trim()
        } else {
            headerValue.trim()
        }

        val regex = Regex("""([a-zA-Z0-9_-]+)\s*=\s*(?:"([^"]*)"|([^,]*))""")
        regex.findAll(cleaned).forEach { matchResult ->
            val key = matchResult.groupValues[1].lowercase()
            val value = matchResult.groupValues[2].ifEmpty { matchResult.groupValues[3] }
            params[key] = value.trim()
        }
        return params
    }

    fun calculateDigestResponse(
        username: String,
        realm: String,
        password: String,
        method: String,
        uri: String,
        nonce: String,
        qop: String? = null,
        nc: String = "00000001",
        cnonce: String = "voiphone" + System.currentTimeMillis().toString(16)
    ): String {
        val ha1 = md5("$username:$realm:$password")
        val ha2 = md5("$method:$uri")

        return if (qop != null && qop.contains("auth", ignoreCase = true)) {
            md5("$ha1:$nonce:$nc:$cnonce:auth:$ha2")
        } else {
            md5("$ha1:$nonce:$ha2")
        }
    }

    fun buildAuthorizationHeader(
        username: String,
        realm: String,
        nonce: String,
        uri: String,
        response: String,
        algorithm: String = "MD5",
        opaque: String? = null,
        qop: String? = null,
        nc: String = "00000001",
        cnonce: String = "voiphone" + System.currentTimeMillis().toString(16)
    ): String {
        val sb = StringBuilder("Digest ")
        sb.append("username=\"$username\", ")
        sb.append("realm=\"$realm\", ")
        sb.append("nonce=\"$nonce\", ")
        sb.append("uri=\"$uri\", ")
        sb.append("response=\"$response\", ")
        sb.append("algorithm=$algorithm")
        if (!opaque.isNullOrBlank()) {
            sb.append(", opaque=\"$opaque\"")
        }
        if (qop != null && qop.contains("auth", ignoreCase = true)) {
            sb.append(", qop=auth, nc=$nc, cnonce=\"$cnonce\"")
        }
        return sb.toString()
    }

    private fun md5(input: String): String {
        val bytes = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
