package com.canon.multicampro.data.network

import okhttp3.Authenticator
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Hardened RFC 2617 HTTP Digest Authenticator for Canon XC Control Protocol (EOS R5 C / C200).
 * Fixes from v3.0.0 audit:
 * - Includes full encodedPath + encodedQuery in digest-uri (required by Canon /-wvhttp-01-/ CGI endpoints).
 * - Tracks monotonically incrementing nonce-count (nc) per server nonce so sequential commands don't trigger 401 loops.
 * - Handles multiple WWW-Authenticate headers and comma-separated qop tokens ("auth,auth-int").
 * - Caps retries at 2 attempts per request chain to prevent infinite auth loops on wrong password.
 */
class DigestAuthAuthenticator(
    private val username: String,
    private val password: String
) : Authenticator {

    private val nonceCounters = ConcurrentHashMap<String, AtomicInteger>()
    private val random = SecureRandom()

    override fun authenticate(route: Route?, response: Response): Request? {
        if (responseCount(response) >= MAX_AUTH_RETRIES) return null

        val digestChallenge = response.headers("WWW-Authenticate")
            .firstOrNull { it.trim().startsWith("Digest", ignoreCase = true) }
            ?: return null

        val params = parseChallengeParams(digestChallenge)
        val realm = params["realm"] ?: return null
        val nonce = params["nonce"] ?: return null
        val opaque = params["opaque"]
        val algorithm = params["algorithm"] ?: "MD5"
        val qopOptions = params["qop"]
            ?.split(",")
            ?.map { it.trim().lowercase() }
            ?: emptyList()

        val selectedQop = when {
            "auth" in qopOptions -> "auth"
            qopOptions.isNotEmpty() -> qopOptions.first()
            else -> null
        }

        val uri = buildDigestUri(response.request)
        val ncValue = nonceCounters.computeIfAbsent(nonce) { AtomicInteger(0) }.incrementAndGet()
        val ncHex = String.format("%08x", ncValue)
        val cnonce = generateCnonce()

        val headerValue = computeAuthorizationHeader(
            method = response.request.method,
            uri = uri,
            realm = realm,
            nonce = nonce,
            qop = selectedQop,
            nc = ncHex,
            cnonce = cnonce,
            opaque = opaque,
            algorithm = algorithm
        )

        return response.request.newBuilder()
            .header("Authorization", headerValue)
            .build()
    }

    fun computeAuthorizationHeader(
        method: String,
        uri: String,
        realm: String,
        nonce: String,
        qop: String?,
        nc: String,
        cnonce: String,
        opaque: String? = null,
        algorithm: String = "MD5"
    ): String {
        val ha1Base = md5Hex("$username:$realm:$password")
        val ha1 = if (algorithm.equals("MD5-sess", ignoreCase = true)) {
            md5Hex("$ha1Base:$nonce:$cnonce")
        } else {
            ha1Base
        }
        val ha2 = md5Hex("$method:$uri")

        val responseDigest = if (qop != null) {
            md5Hex("$ha1:$nonce:$nc:$cnonce:$qop:$ha2")
        } else {
            md5Hex("$ha1:$nonce:$ha2")
        }

        return buildString {
            append("Digest ")
            append("username=\"").append(escapeQuoted(username)).append("\", ")
            append("realm=\"").append(escapeQuoted(realm)).append("\", ")
            append("nonce=\"").append(escapeQuoted(nonce)).append("\", ")
            append("uri=\"").append(escapeQuoted(uri)).append("\", ")
            if (qop != null) {
                append("qop=").append(qop).append(", ")
                append("nc=").append(nc).append(", ")
                append("cnonce=\"").append(cnonce).append("\", ")
            }
            if (!opaque.isNullOrEmpty()) {
                append("opaque=\"").append(escapeQuoted(opaque)).append("\", ")
            }
            append("algorithm=").append(algorithm).append(", ")
            append("response=\"").append(responseDigest).append("\"")
        }
    }

    private fun buildDigestUri(request: Request): String {
        val url = request.url
        val path = url.encodedPath
        val query = url.encodedQuery
        return if (query.isNullOrEmpty()) path else "$path?$query"
    }

    private fun generateCnonce(): String {
        val bytes = ByteArray(8)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun responseCount(response: Response): Int {
        var count = 1
        var prior = response.priorResponse
        while (prior != null) {
            count++
            prior = prior.priorResponse
        }
        return count
    }

    companion object {
        private const val MAX_AUTH_RETRIES = 2
        private val PARAM_REGEX = Regex("""(\w+)=(?:"([^"]*)"|([^,\s]*))""")

        fun parseChallengeParams(header: String): Map<String, String> {
            val body = header.trim().removePrefix("Digest").removePrefix("digest").trim()
            val result = mutableMapOf<String, String>()
            for (match in PARAM_REGEX.findAll(body)) {
                val key = match.groupValues[1].lowercase()
                val value = if (match.groupValues[2].isNotEmpty()) match.groupValues[2] else match.groupValues[3]
                result[key] = value
            }
            return result
        }

        fun md5Hex(input: String): String {
            val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }

        private fun escapeQuoted(value: String): String =
            value.replace("\\", "\\\\").replace("\"", "\\\"")
    }
}
