package terminal.domain

import kotlin.time.Instant

/** One request to Host. [amount] is in cents; [stan] is six digits; [transmittedAt] is when it was sent. */
data class HostRequest(
    val type: TransactionType,
    val stan: String,
    val transmittedAt: Instant,
    val pan: String,
    val amount: Long,
)

/**
 * Asks Host to undo the request it was sent under [stan]. [pan] and [amount] must match that request.
 * [transmittedAt] is when the Reversal was first sent, so it stays the same on every retry.
 * [repeat] is ISO 8583's repeat indicator: false on the first attempt, true on every retry.
 */
data class ReversalRequest(
    val stan: String,
    val transmittedAt: Instant,
    val pan: String,
    val amount: Long,
    val repeat: Boolean,
)

data class HostResponse(val approved: Boolean)

/**
 * The Terminal's link to Host. Both calls must stop waiting when their coroutine is cancelled: that is how
 * the engine enforces its time limits, so a call that carries on would hold the transaction open.
 */
interface HostClient {
    /**
     * Sends [request] and suspends until Host answers.
     *
     * Connecting needs its own time limit, well under the engine's 10 second Host Timeout. Otherwise a Host that
     * can't be reached looks like one that didn't answer, and the engine reverses a request that was never sent.
     *
     * @throws RequestNotSentException only if it is certain that Host can't have received the request, including
     * when connecting takes too long.
     * If any of it may have been sent, throw something else: Host may have acted on it.
     */
    suspend fun send(request: HostRequest): HostResponse

    /**
     * Sends [request] and suspends until Host acknowledges it. A Reversal is never declined, so returning
     * means it worked and any exception means it may not have.
     */
    suspend fun sendReversal(request: ReversalRequest)
}

/** The request never left the terminal, for example because the connection was refused. */
class RequestNotSentException(message: String, cause: Throwable? = null) : Exception(message, cause)
