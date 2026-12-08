package com.stratai.gym.saas.shared

/**
 * Removes credentials from text that may carry a JDBC URL or a host string, so a connection failure can be reported
 * without leaking them. pgjdbc reports a URL such as `jdbc:postgresql://user:password@host/db` as an unknown host
 * `user:password@host`, so the userinfo shows up in exception messages.
 */
object ConnectionDetailsRedactor {
    private const val MASK = "***"

    /** `user:password@` or `user@` right after `//`. */
    private val urlUserinfo = Regex("(//)[^/\\s@?#]+@")

    /** `user:password@host` with no scheme, as in an UnknownHostException message. */
    private val bareUserinfo = Regex("(?<![\\w/.-])[\\w.~%-]+:[^\\s@/]+@(?=[\\w.-])")

    /** `password=...` and `user=...` query or property parameters. */
    private val credentialParameter = Regex("(?i)\\b(password|user|pwd)=[^&\\s;]*")

    /** The [text] with userinfo and `password=`/`user=` parameters masked. */
    fun redact(text: String): String = text
        .replace(urlUserinfo, "$1$MASK@")
        .replace(bareUserinfo, "$MASK@")
        .replace(credentialParameter) { "${it.groupValues[1]}=$MASK" }

    /** Whether a JDBC [url] carries credentials in its userinfo or its parameters. */
    fun hasEmbeddedCredentials(url: String?): Boolean =
        url != null && (urlUserinfo.containsMatchIn(url) || credentialParameter.containsMatchIn(url))
}
