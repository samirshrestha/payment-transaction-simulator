package terminal.domain

import kotlinx.coroutines.Job

/** Where the current transaction is in its lifecycle. See `terminal\CONTEXT.md`. */
sealed interface TerminalState {
    data object Idle : TerminalState
    data object Authorizing : TerminalState
    data object Approved : TerminalState
    data object Declined : TerminalState
    data object Cancelled : TerminalState
    data object ConnectionFailed : TerminalState
    data object Reversing : TerminalState
    data object Reversed : TerminalState
    data object ReversalFailed : TerminalState

    /**
     * Waiting for a card. Not an object: each read gets its own instance, equal only to itself.
     * [cardRead] is what cancel() interrupts.
     */
    class CardReading(internal val cardRead: Job) : TerminalState

    /** The card has been read and nothing has been sent yet. One instance per read, as above. */
    class CardPresented : TerminalState

    /** The card couldn't be read. Holds the transaction so the operator can retry without re-entering it. */
    data class CardReadFailed(val amount: Long, val type: TransactionType) : TerminalState
}
