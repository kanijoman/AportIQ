package com.aportiq.core.data

import java.io.IOException

/**
 * Keeps provider credentials out of exceptions (CLAUDE.md rule 9). Tokens travel in query strings
 * (EODHD `api_token`), and some JDK exceptions quote the full URL in their message, so a failure is
 * never wrapped with its original cause: [sanitizedCause] keeps the error type and a redacted message,
 * without the cause chain.
 */
internal object SecretRedaction {
    private val secretParameter = Regex("""(?i)\b(api_token|api_key|apikey|access_key|token)=[^&\s"'<>]+""")

    fun redact(text: String): String = secretParameter.replace(text) { "${it.groupValues[1]}=***" }

    fun sanitizedCause(error: Throwable): Throwable =
        IOException("${error.javaClass.simpleName}: ${redact(error.message.orEmpty())}")
}
