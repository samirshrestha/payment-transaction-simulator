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

    /** Runs one transaction from card read to Host's answer. [amount] is in cents. */
    suspend fun start(amount: Long, type: TransactionType): CommandResult {
        _state.value = TerminalState.CardReading
        val card = cardReader.readCard()

        _state.value = TerminalState.CardPresented
        val pan = checkNotNull(card.valueOf(EmvTag.PAN)).trimEnd('F')

        _state.value = TerminalState.Authorizing
        val response = hostClient.send(
            HostRequest(type = type, stan = "000001", pan = pan, amount = amount),
        )

        _state.value = if (response.approved) TerminalState.Approved else TerminalState.Declined
        return CommandResult.ACCEPTED
    }
}