package terminal.domain

interface CardReader {
    /**
     * Suspends until a card has been presented and read. Must stop waiting when its coroutine is
     * cancelled, so that a cancelled read can't take the next transaction's tap.
     *
     * @throws CardReadException if the card can't be read. The transaction stays open for a retry.
     * Any other exception reaches the engine's caller, even one thrown while the read was being cancelled.
     * A CancellationException, such as the reader's own timeout, is not passed on if cancel() was called
     * before the engine handled it.
     */
    suspend fun readCard(): CardData
}

class CardReadException(message: String) : Exception(message)
