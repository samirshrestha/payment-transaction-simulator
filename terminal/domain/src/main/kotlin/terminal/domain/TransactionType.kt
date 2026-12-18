package terminal.domain

/** What the operator can start. Reversal and Financial Advice are sent by the engine itself, never started. */
enum class TransactionType {
    AUTHORIZATION,
    FINANCIAL,
}
