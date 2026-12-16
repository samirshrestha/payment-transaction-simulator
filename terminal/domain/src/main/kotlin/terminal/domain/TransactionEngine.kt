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
        return runTransaction(amount, type)
    }

    /** Reads the card again after a failed read, for the same amount and type. */
    suspend fun retry(): CommandResult {
        val failedTerminalState =
            _state.value as? TerminalState.CardReadFailed ?: return CommandResult.NOT_APPLICABLE
        if (!_state.compareAndSet(failedTerminalState, TerminalState.CardReading)) {
            return CommandResult.NOT_APPLICABLE
        }
        return runTransaction(failedTerminalState.amount, failedTerminalState.type)
    }

    /** The flow shared by [start] and [retry]. The caller has already moved to CardReading. */
    private suspend fun runTransaction(amount: Long, type: TransactionType): CommandResult {
        val pan = readPan()
        if (pan == null) {
            _state.value = TerminalState.CardReadFailed(amount, type)
            return CommandResult.ACCEPTED
        }
        _state.value = TerminalState.CardPresented

        _state.value = TerminalState.Authorizing
        val response = hostClient.send(
            HostRequest(type = type, stan = nextStan(), pan = pan, amount = amount),
        )

        _state.value = if (response.approved) TerminalState.Approved else TerminalState.Declined
        return CommandResult.ACCEPTED
    }

    /** The card's PAN, or null if the card couldn't be read. */
    private suspend fun readPan(): String? = try {
        cardReader.readCard().valueOf(EmvTag.PAN)?.trimEnd('F')
    } catch (_: CardReadException) {
        null
    }

    /** Returns to Idle from a finished state. Ignored while a transaction is still open. */
    fun reset() {
        val current = _state.value
        if (current.canReset) _state.compareAndSet(current, TerminalState.Idle)
    }

    /** Abandons a transaction whose card read failed. NOT_APPLICABLE in any other state. */
    fun cancel(): CommandResult {
        val failed =
            _state.value as? TerminalState.CardReadFailed ?: return CommandResult.NOT_APPLICABLE
        return if (_state.compareAndSet(failed, TerminalState.Cancelled)) {
            CommandResult.ACCEPTED
        } else {
            CommandResult.NOT_APPLICABLE
        }
    }

    /** The next six-digit STAN, wrapping from 999999 back to 000001. */
    private fun nextStan(): String {
        lastStan = lastStan % 999_999 + 1
        return lastStan.toString().padStart(6, '0')
    }
}

private val TerminalState.canReset: Boolean
    get() = when (this) {
        TerminalState.Approved, TerminalState.Declined, TerminalState.Cancelled, TerminalState.ConnectionFailed, TerminalState.Reversed, TerminalState.ReversalFailed -> true

        TerminalState.Idle, TerminalState.CardReading, TerminalState.CardPresented, TerminalState.Authorizing, TerminalState.Reversing,
            // Still an open transaction: it is left by retry() or cancel(), never dropped by reset
        is TerminalState.CardReadFailed -> false
    }