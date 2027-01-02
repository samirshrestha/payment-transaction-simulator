package terminal.domain

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/** Drives one transaction at a time through its lifecycle. The only writer of [state]. */
class TransactionEngine(
    private val cardReader: CardReader,
    private val hostClient: HostClient,
    private val clock: Clock = Clock.System,
) {
    private val _state = MutableStateFlow<TerminalState>(TerminalState.Idle)
    val state: StateFlow<TerminalState> = _state.asStateFlow()
    private var lastStan = 0

    private companion object {
        /** In cents. The upper limit is the 12 digits of ISO 8583 field 4. */
        val ALLOWED_AMOUNTS = 1L..999_999_999_999L

        /** How long Host has to answer before the request is reversed. */
        val HOST_TIMEOUT = 10.seconds

        /** From the start of one attempt to the start of the next. Also how long each attempt has to succeed. */
        val RETRY_INTERVAL = 5.seconds
        const val MAX_ATTEMPTS = 3
    }

    /**
     * Runs one transaction from card read to its outcome, unless [cancel] ends it before anything is sent.
     * A request that may have reached Host but gets no answer is reversed. [amount] is in cents.
     *
     * If the caller is cancelled before the request is sent, the transaction ends in Cancelled. After that it
     * runs to its outcome first, which can take 25 seconds, and [state] has the result.
     *
     * @return [CommandResult.ACCEPTED] if the transaction was started, however it turned out, including cancelled.
     * [CommandResult.BUSY] without touching anything unless the engine is Idle.
     * [CommandResult.INVALID_AMOUNT] for an amount outside 1 to 999,999,999,999 cents.
     */
    suspend fun start(amount: Long, type: TransactionType): CommandResult {
        if (amount !in ALLOWED_AMOUNTS) return CommandResult.INVALID_AMOUNT
        return runTransaction(TerminalState.Idle, amount, type, refusal = CommandResult.BUSY)
    }

    /** Reads the card again after a failed read, for the same amount and type. */
    suspend fun retry(): CommandResult {
        val failed = _state.value as? TerminalState.CardReadFailed ?: return CommandResult.NOT_APPLICABLE
        return runTransaction(failed, failed.amount, failed.type, refusal = CommandResult.NOT_APPLICABLE)
    }

    /**
     * The flow shared by [start] and [retry]: moves from [from] to CardReading and carries on from there.
     * Returns [refusal] if the engine is no longer in [from].
     */
    private suspend fun runTransaction(
        from: TerminalState,
        amount: Long,
        type: TransactionType,
        refusal: CommandResult,
    ): CommandResult = coroutineScope {
        // Lazy, so the reader isn't touched unless this call wins the move to CardReading
        val cardRead = async(start = CoroutineStart.LAZY) { readPan() }
        val reading = TerminalState.CardReading(cardRead)
        if (!_state.compareAndSet(from, reading)) {
            cardRead.cancel()
            return@coroutineScope refusal
        }
        // Nothing has been sent yet, so any failure here can safely end the transaction
        val pan = try {
            // Also throws if the caller was cancelled, even when the reader ignored it
            cardRead.join()
            // cancel() got there first and has already set the state
            if (_state.value !== reading) return@coroutineScope CommandResult.ACCEPTED
            cardRead.await()
        } catch (e: Throwable) {
            _state.compareAndSet(reading, TerminalState.Cancelled)
            throw e
        }
        if (pan == null) {
            _state.compareAndSet(reading, TerminalState.CardReadFailed(amount, type))
            return@coroutineScope CommandResult.ACCEPTED
        }

        // From here each move only happens if cancel() hasn't got in first
        val presented = TerminalState.CardPresented()
        if (!_state.compareAndSet(reading, presented)) return@coroutineScope CommandResult.ACCEPTED
        // The last chance to stop for a cancelled caller: NonCancellable below hides it from the send
        if (!isActive) {
            _state.compareAndSet(presented, TerminalState.Cancelled)
            ensureActive()
        }
        // The point of no return
        if (!_state.compareAndSet(presented, TerminalState.Authorizing)) {
            return@coroutineScope CommandResult.ACCEPTED
        }
        // Host may act on the request from here on, so a cancelled caller can't abandon it
        withContext(NonCancellable) {
            authorize(
                HostRequest(
                    type = type,
                    stan = nextStan(),
                    transmittedAt = clock.now(),
                    pan = pan,
                    amount = amount,
                ),
            )
        }
        CommandResult.ACCEPTED
    }

    /** Sends [request] and settles the transaction on Host's answer, reversing it if there isn't one. */
    private suspend fun authorize(request: HostRequest) {
        val response = try {
            withTimeoutOrNull(HOST_TIMEOUT) { hostClient.send(request) }
        } catch (_: RequestNotSentException) {
            // Host never got it, so there is nothing to reverse.
            _state.value = TerminalState.ConnectionFailed
            return
        } catch (_: Exception) {
            // Any other failure may have reached Host
            null
        }
        if (response == null) {
            reverse(request)
        } else {
            _state.value = if (response.approved) TerminalState.Approved else TerminalState.Declined
        }
    }

    /** Undoes [request], which Host may or may not have acted on. */
    private suspend fun reverse(request: HostRequest) {
        _state.value = TerminalState.Reversing
        // Built once, so that every retry carries the time of the first attempt
        val reversal = ReversalRequest(
            stan = request.stan,
            transmittedAt = clock.now(),
            pan = request.pan,
            amount = request.amount,
            repeat = false,
        )
        val acknowledged = sendWithRetry { repeat -> hostClient.sendReversal(reversal.copy(repeat = repeat)) }
        _state.value = if (acknowledged) TerminalState.Reversed else TerminalState.ReversalFailed
    }

    /**
     * Calls [send] until it returns, starting an attempt every [RETRY_INTERVAL], at most [MAX_ATTEMPTS] times.
     * [send] is told whether the attempt is a repeat.
     *
     * @return whether any attempt succeeded.
     */
    private suspend fun sendWithRetry(send: suspend (repeat: Boolean) -> Unit): Boolean {
        for (attempt in 1..MAX_ATTEMPTS) {
            val succeeded = withTimeoutOrNull(RETRY_INTERVAL) {
                try {
                    send(attempt > 1)
                    true
                } catch (_: Exception) {
                    // Failed early, so wait out the interval, unless this was the last attempt
                    if (attempt < MAX_ATTEMPTS) awaitCancellation()
                    false
                }
            }
            if (succeeded == true) return true
        }
        return false
    }

    /** The card's PAN, or null if the card couldn't be read. */
    private suspend fun readPan(): String? = try {
        cardReader.readCard().valueOf(EmvTag.PAN)?.trimEnd('F')
            ?.takeIf { pan -> pan.isNotEmpty() && pan.all { it in '0'..'9' } }
    } catch (_: CardReadException) {
        null
    }

    /** Returns to Idle from a finished state. Ignored while a transaction is still open. */
    fun reset() {
        val current = _state.value
        if (current.canReset) _state.compareAndSet(current, TerminalState.Idle)
    }

    /** Abandons a transaction that hasn't been sent to Host. NOT_APPLICABLE in any other state. */
    fun cancel(): CommandResult {
        // getAndUpdate tries again if the transaction moves on between reading the state and swapping it
        val previous = _state.getAndUpdate { if (it.canCancel) TerminalState.Cancelled else it }
        if (!previous.canCancel) return CommandResult.NOT_APPLICABLE
        if (previous is TerminalState.CardReading) previous.cardRead.cancel()
        return CommandResult.ACCEPTED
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
        TerminalState.ReversalFailed -> true

        // CardReadFailed is still an open transaction: it is left by retry() or cancel(), never dropped by reset
        TerminalState.Idle,
        is TerminalState.CardReading,
        is TerminalState.CardPresented,
        TerminalState.Authorizing,
        TerminalState.Reversing,
        is TerminalState.CardReadFailed -> false
    }

private val TerminalState.canCancel: Boolean
    get() = when (this) {
        is TerminalState.CardReading,
        is TerminalState.CardPresented,
        is TerminalState.CardReadFailed -> true

        TerminalState.Idle,
        TerminalState.Authorizing,
        TerminalState.Approved,
        TerminalState.Declined,
        TerminalState.Cancelled,
        TerminalState.ConnectionFailed,
        TerminalState.Reversing,
        TerminalState.Reversed,
        TerminalState.ReversalFailed -> false
    }
