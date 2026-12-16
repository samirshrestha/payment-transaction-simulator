package terminal.domain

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

/** Approves unless a test replaces [respond]. Records every request it is given. */
class FakeHostClient : HostClient {
    val requests = mutableListOf<HostRequest>()
    var respond: suspend (HostRequest) -> HostResponse = { HostResponse(approved = true) }

    override suspend fun send(request: HostRequest): HostResponse {
        requests += request
        return respond(request)
    }
}
