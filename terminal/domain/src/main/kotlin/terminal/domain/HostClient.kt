package terminal.domain

/** One request to Host. [amount] is in cents; [stan] is six digits. */
data class HostRequest(
    val type: TransactionType,
    val stan: String,
    val pan: String,
    val amount: Long,
)

data class HostResponse(val approved: Boolean)

/** The Terminal's link to Host. */
interface HostClient {
    /** Sends [request] and suspends until Host answers. */
    suspend fun send(request: HostRequest): HostResponse
}