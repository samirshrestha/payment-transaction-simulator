package terminal.domain

interface CardReader {
    /**
     * Suspends until a card has been presented and read.
     *
     * @throws CardReadException if the card can't be read
     */
    suspend fun readCard(): CardData
}

class CardReadException(message: String) : Exception(message)
