package terminal.domain

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Drives one transaction at a time through its lifecycle. The only writer of [state]. */
class TransactionEngine(
    private val cardReader: CardReader,
    private val hostClient: HostClient,
) {
    private val _state = MutableStateFlow<TerminalState>(TerminalState.Idle)
    val state: StateFlow<TerminalState> = _state.asStateFlow()
    private var lastStan = 0

    /**
     * Runs one transaction from card read to Host's answer. [amount] is in cents.
     * Returns [CommandResult.BUSY] without touching anything unless the engine is Idle.
     * */
    suspend fun start(amount: Long, type: TransactionType): CommandResult {
        if (!_state.compareAndSet(TerminalState.Idle, TerminalState.CardReading)) {
            return CommandResult.BUSY
        }
        val card = cardReader.readCard()

        _state.value = TerminalState.CardPresented
        val pan = checkNotNull(card.valueOf(EmvTag.PAN)).trimEnd('F')

        _state.value = TerminalState.Authorizing
        val response = hostClient.send(
            HostRequest(type = type, stan = nextStan(), pan = pan, amount = amount),
        )

        _state.value = if (response.approved) TerminalState.Approved else TerminalState.Declined
        return CommandResult.ACCEPTED
    }

    /** Returns to Idle once a transaction is over. Ignored while one is in progress. */
    fun reset() {
        if (_state.value.canReset) _state.value = TerminalState.Idle
    }

    /** The next six-digit STAN, wrapping from 999999 back to 000001. */
    private fun nextStan(): String {
        lastStan = lastStan % 999_999 + 1
        return lastStan.toString().padStart(6, '0')
    }
}

private val TerminalState.canReset: Boolean
    get() = when (this) {
        TerminalState.Approved,
        TerminalState.Declined,
        TerminalState.Cancelled,
        TerminalState.ConnectionFailed,
        TerminalState.Reversed,
        TerminalState.ReversalFailed,
        is TerminalState.CardReadFailed -> true

        TerminalState.Idle,
        TerminalState.CardReading,
        TerminalState.CardPresented,
        TerminalState.Authorizing,
        TerminalState.Reversing -> false
    }