package com.stratai.gym.saas.shared

/**
 * Removes credentials from text that may carry a JDBC URL or a host string, so a connection failure can be reported
 * without leaking them. pgjdbc reports a URL such as `jdbc:postgresql://user:password@host/db` as an unknown host
 * `user:password@host`, so the userinfo shows up in exception messages.
 *
 * A password may itself contain `@`, `/`, `?` or `:`, so the userinfo is taken to end at the LAST `@` of the token, not
 * the first one, and any `@` in a JDBC URL counts as embedded credentials.
 */
object ConnectionDetailsRedactor {
    private const val MASK = "***"

    /** Everything from `//` to the last `@` of the token: `user:password@`. */
    private val urlUserinfo = Regex("""(//)\S*@""")

    /** `user:password@host` with no scheme, as in an UnknownHostException message. */
    private val bareUserinfo = Regex("""(?<![\w/.-])[\w.~%-]+:(?:(?!//)\S)*@(?=[\w.-])""")

    /** `password=...`, `user=...` and `pwd=...` query or property parameters. */
    private val credentialParameter = Regex("""(?i)\b(password|user|pwd)=[^&\s;]*""")

    /** The [text] with userinfo and `password=`/`user=` parameters masked. */
    fun redact(text: String): String = text
        .replace(urlUserinfo, "$1$MASK@")
        .replace(bareUserinfo, "$MASK@")
        .replace(credentialParameter) { "${it.groupValues[1]}=$MASK" }

    /** Whether a JDBC [url] carries credentials: any `@` (a legitimate PostgreSQL URL has none) or a credential parameter. */
    fun hasEmbeddedCredentials(url: String?): Boolean =
        url != null && ('@' in url || credentialParameter.containsMatchIn(url))
}
