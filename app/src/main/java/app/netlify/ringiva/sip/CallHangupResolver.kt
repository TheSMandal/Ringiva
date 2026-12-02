package app.netlify.ringiva.sip

object CallHangupResolver {

    fun resolveDisconnectReason(statusCode: Int, statusText: String?): String {
        return when (statusCode) {
            200 -> "Call Ended Normally"
            401, 403 -> "Authentication Failed (Check credentials)"
            404 -> "User Not Found"
            408 -> "Request Timeout (Server or peer not responding)"
            480 -> "Temporarily Unavailable"
            486 -> "Busy Here"
            487 -> "Call Cancelled"
            488 -> "Not Acceptable Here (Codec or media mismatch)"
            500, 503 -> "Service Unavailable"
            603 -> "Call Declined"
            else -> statusText?.ifBlank { null } ?: "Call Ended ($statusCode)"
        }
    }
}
