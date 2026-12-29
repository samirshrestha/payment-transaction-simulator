package terminal.domain

/** One request to Host. [amount] is in cents; [stan] is six digits. */
data class HostRequest(val type: TransactionType, val stan: String, val pan: String, val amount: Long)

data class HostResponse(val approved: Boolean)

/** The Terminal's link to Host. */
interface HostClient {
    /**
     * Sends [request] and suspends until Host answers.
     *
     * @throws RequestNotSentException only if it is certain that Host can't have received the request.
     * If any of it may have been sent, throw something else: Host may have acted on it.
     */
    suspend fun send(request: HostRequest): HostResponse
}

/** The request never left the terminal, for example because the connection was refused. */
class RequestNotSentException(message: String, cause: Throwable? = null) : Exception(message, cause)
