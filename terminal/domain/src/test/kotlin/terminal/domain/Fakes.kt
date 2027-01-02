package terminal.domain

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

val TEST_CARD = CardData(
    listOf(
        Tlv(EmvTag.AID, "A0000000031010"),
        Tlv(EmvTag.PAN, "4111111111111111"),
        Tlv(EmvTag.EXPIRY, "281231"),
        Tlv(EmvTag.CRYPTOGRAM, "1A2B3C4D5E6F7081"),
        Tlv(EmvTag.CVM_RESULTS, "1F0302"),
        Tlv(EmvTag.POS_ENTRY_MODE, "07"),
    ),
)

/** Reads [TEST_CARD] unless a test replaces [onRead]. */
class FakeCardReader : CardReader {
    var onRead: suspend () -> CardData = { TEST_CARD }

    override suspend fun readCard(): CardData = onRead()
}

/**
 * Approves unless a test replaces [respond], and acknowledges Reversals unless it replaces [acknowledge].
 * Records every request it is given.
 */
class FakeHostClient : HostClient {
    val requests = mutableListOf<HostRequest>()
    var respond: suspend (HostRequest) -> HostResponse = { HostResponse(approved = true) }

    val reversals = mutableListOf<ReversalRequest>()
    var acknowledge: suspend (ReversalRequest) -> Unit = {}

    override suspend fun send(request: HostRequest): HostResponse {
        requests += request
        return respond(request)
    }

    override suspend fun sendReversal(request: ReversalRequest) {
        reversals += request
        acknowledge(request)
    }
}

/** Follows a test's virtual time: [START], plus however long the test has waited so far. */
@OptIn(ExperimentalCoroutinesApi::class)
class VirtualClock(private val scheduler: TestCoroutineScheduler) : Clock {
    override fun now(): Instant = START + scheduler.currentTime.milliseconds

    companion object {
        val START = Instant.parse("2027-01-02T15:30:45Z")
    }
}
