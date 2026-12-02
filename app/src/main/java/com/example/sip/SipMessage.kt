package com.example.sip

data class SipMessage(
    val isResponse: Boolean,
    val method: String = "",
    val requestUri: String = "",
    val statusCode: Int = 0,
    val reasonPhrase: String = "",
    val headers: MutableMap<String, String> = mutableMapOf(),
    var body: String = ""
) {
    fun getHeader(name: String): String? {
        val lower = name.lowercase()
        return headers.entries.find { it.key.lowercase() == lower }?.value
    }

    fun setHeader(name: String, value: String) {
        headers[name] = value
    }

    fun toRawString(): String {
        val sb = StringBuilder()
        if (isResponse) {
            sb.append("SIP/2.0 $statusCode $reasonPhrase\r\n")
        } else {
            sb.append("$method $requestUri SIP/2.0\r\n")
        }

        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        headers["Content-Length"] = bodyBytes.size.toString()

        for ((key, value) in headers) {
            sb.append("$key: $value\r\n")
        }
        sb.append("\r\n")
        if (body.isNotEmpty()) {
            sb.append(body)
        }
        return sb.toString()
    }

    companion object {
        fun parse(raw: String): SipMessage? {
            val lines = raw.split("\r\n")
            if (lines.isEmpty()) return null

            val startLine = lines[0].trim()
            if (startLine.isEmpty()) return null

            val isResponse = startLine.startsWith("SIP/2.0", ignoreCase = true)
            var method = ""
            var requestUri = ""
            var statusCode = 0
            var reasonPhrase = ""

            if (isResponse) {
                val parts = startLine.split(" ", limit = 3)
                if (parts.size >= 2) {
                    statusCode = parts[1].toIntOrNull() ?: 0
                    reasonPhrase = if (parts.size >= 3) parts[2] else ""
                }
            } else {
                val parts = startLine.split(" ", limit = 3)
                if (parts.size >= 2) {
                    method = parts[0]
                    requestUri = parts[1]
                }
            }

            val headers = mutableMapOf<String, String>()
            var i = 1
            while (i < lines.size) {
                val line = lines[i]
                if (line.isEmpty()) {
                    i++
                    break
                }
                val colonIdx = line.indexOf(':')
                if (colonIdx > 0) {
                    val hName = line.substring(0, colonIdx).trim()
                    val hVal = line.substring(colonIdx + 1).trim()
                    headers[hName] = hVal
                }
                i++
            }

            val body = if (i < lines.size) {
                lines.subList(i, lines.size).joinToString("\r\n")
            } else ""

            return SipMessage(
                isResponse = isResponse,
                method = method,
                requestUri = requestUri,
                statusCode = statusCode,
                reasonPhrase = reasonPhrase,
                headers = headers,
                body = body
            )
        }
    }
}
