package dev.danilocordeiro.gateway.web

import org.slf4j.MDC

/**
 * WebFlux does not propagate ThreadLocal state across reactive stages, so MDC is only
 * trustworthy for the duration of a single synchronous block. Every log call in this
 * codebase goes through here rather than raw `MDC.put`, to keep that scope explicit
 * and guarantee cleanup even when the block throws.
 */
object LoggingContext {
    private const val REQUEST_ID_KEY = "request_id"
    private const val SUBJECT_KEY = "subject"

    fun <T> withContext(requestId: String, subject: String? = null, block: () -> T): T {
        MDC.put(REQUEST_ID_KEY, requestId)
        if (subject != null) {
            MDC.put(SUBJECT_KEY, subject)
        }
        try {
            return block()
        } finally {
            MDC.remove(REQUEST_ID_KEY)
            MDC.remove(SUBJECT_KEY)
        }
    }
}
