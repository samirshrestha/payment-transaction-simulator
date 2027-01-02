package terminal.domain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class TransactionEngineTest {

    /** Collects every state the engine passes through, starting with the current one. */
    private fun TestScope.recordStates(engine: TransactionEngine): List<TerminalState> {
        val states = mutableListOf<TerminalState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            engine.state.toList(states)
        }
        return states
    }

    @Test
    fun `a new engine is Idle`() {
        val engine = TransactionEngine(FakeCardReader(), FakeHostClient())

        assertEquals(TerminalState.Idle, engine.state.value)
    }

    @Test
    fun `an approved authorization passes through each state in order`() = runTest {
        val engine = TransactionEngine(FakeCardReader(), FakeHostClient())
        val states = recordStates(engine)

        val result = engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION)

        assertEquals(CommandResult.ACCEPTED, result)
        assertEquals(
            listOf(
                TerminalState.Idle::class,
                TerminalState.CardReading::class,
                TerminalState.CardPresented::class,
                TerminalState.Authorizing::class,
                TerminalState.Approved::class,
            ),
            states.map { it::class },
        )
    }

    @Test
    fun `a declined transaction ends in Declined`() = runTest {
        val hostClient = FakeHostClient().apply { respond = { HostResponse(approved = false) } }
        val engine = TransactionEngine(FakeCardReader(), hostClient)

        engine.start(amount = 6_000, type = TransactionType.FINANCIAL)

        assertEquals(TerminalState.Declined, engine.state.value)
    }

    @Test
    fun `a request that can't be sent ends in ConnectionFailed without a retry`() = runTest {
        val hostClient = FakeHostClient().apply {
            respond = { throw RequestNotSentException("Connection refused") }
        }
        val engine = TransactionEngine(FakeCardReader(), hostClient)
        val states = recordStates(engine)

        val result = engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION)

        assertEquals(CommandResult.ACCEPTED, result)
        assertEquals(
            listOf(
                TerminalState.Idle::class,
                TerminalState.CardReading::class,
                TerminalState.CardPresented::class,
                TerminalState.Authorizing::class,
                TerminalState.ConnectionFailed::class,
            ),
            states.map { it::class },
        )
        assertEquals(1, hostClient.requests.size)
    }

    @Test
    fun `a link that drops after sending is reversed without waiting for the Host Timeout`() = runTest {
        val hostClient = FakeHostClient().apply {
            respond = { throw IOException("Connection reset while waiting for Host") }
        }
        val engine = TransactionEngine(FakeCardReader(), hostClient)

        val result = engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION)

        assertEquals(CommandResult.ACCEPTED, result)
        assertEquals(TerminalState.Reversed, engine.state.value)
        assertEquals("000001", hostClient.reversals.single().stan)
        assertEquals(0, currentTime)
    }

    @Test
    fun `no answer within the Host Timeout moves to Reversing`() = runTest {
        val hostClient = FakeHostClient().apply {
            respond = { awaitCancellation() }
            acknowledge = { awaitCancellation() }
        }
        val engine = TransactionEngine(FakeCardReader(), hostClient)
        backgroundScope.launch { engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION) }

        advanceTimeBy(10_000.milliseconds)
        assertEquals(TerminalState.Authorizing, engine.state.value)

        runCurrent()
        assertEquals(TerminalState.Reversing, engine.state.value)
    }

    @Test
    fun `an acknowledged Reversal ends in Reversed and carries the original STAN`() = runTest(timeout = 5.seconds) {
        val hostClient = FakeHostClient().apply { respond = { awaitCancellation() } }
        val engine = TransactionEngine(FakeCardReader(), hostClient, VirtualClock(testScheduler))

        val result = engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION)

        assertEquals(CommandResult.ACCEPTED, result)
        assertEquals(TerminalState.Reversed, engine.state.value)
        assertEquals(
            listOf(
                ReversalRequest(
                    stan = "000001",
                    transmittedAt = VirtualClock.START + 10.seconds,
                    pan = "4111111111111111",
                    amount = 1_000,
                    repeat = false,
                ),
            ),
            hostClient.reversals,
        )
    }

    @Test
    fun `an unanswered Reversal is tried three times, five seconds apart`() = runTest(timeout = 5.seconds) {
        val attempts = mutableListOf<Pair<Long, ReversalRequest>>()
        val hostClient = FakeHostClient().apply {
            respond = { awaitCancellation() }
            acknowledge = {
                attempts += currentTime to it
                awaitCancellation()
            }
        }
        val engine = TransactionEngine(FakeCardReader(), hostClient, VirtualClock(testScheduler))

        engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION)

        val first = ReversalRequest(
            stan = "000001",
            transmittedAt = VirtualClock.START + 10.seconds,
            pan = "4111111111111111",
            amount = 1_000,
            repeat = false,
        )
        val retry = first.copy(repeat = true)
        assertEquals(listOf(10_000L to first, 15_000L to retry, 20_000L to retry), attempts)
        assertEquals(TerminalState.ReversalFailed, engine.state.value)
        assertEquals(25_000, currentTime)
    }

    @Test
    fun `a Reversal carries its own time, and every retry repeats it`() = runTest(timeout = 5.seconds) {
        val hostClient = FakeHostClient().apply {
            respond = { awaitCancellation() }
            acknowledge = { awaitCancellation() }
        }
        val engine = TransactionEngine(FakeCardReader(), hostClient, VirtualClock(testScheduler))

        engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION)

        assertEquals(VirtualClock.START, hostClient.requests.single().transmittedAt)
        val reversalSentAt = VirtualClock.START + 10.seconds
        assertEquals(List(3) { reversalSentAt }, hostClient.reversals.map { it.transmittedAt })
    }

    @Test
    fun `a Reversal that fails at once still waits five seconds before each retry`() = runTest {
        val attemptTimes = mutableListOf<Long>()
        val hostClient = FakeHostClient().apply {
            respond = { throw IOException("Connection reset while waiting for Host") }
            acknowledge = {
                attemptTimes += currentTime
                throw RequestNotSentException("Connection refused")
            }
        }
        val engine = TransactionEngine(FakeCardReader(), hostClient)

        engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION)

        assertEquals(listOf(0L, 5_000L, 10_000L), attemptTimes)
        assertEquals(TerminalState.ReversalFailed, engine.state.value)
        assertEquals(10_000, currentTime, "nothing is left to wait for after the last attempt")
    }

    @Test
    fun `a retry that is acknowledged ends in Reversed and stops retrying`() = runTest {
        val hostClient = FakeHostClient().apply {
            respond = { throw IOException("Connection reset while waiting for Host") }
            acknowledge = { if (!it.repeat) throw IOException("Connection reset again") }
        }
        val engine = TransactionEngine(FakeCardReader(), hostClient)

        engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION)

        assertEquals(TerminalState.Reversed, engine.state.value)
        assertEquals(listOf(false, true), hostClient.reversals.map { it.repeat })
    }

    @Test
    fun `after ConnectionFailed the next transaction goes through with a new STAN`() = runTest {
        val hostClient = FakeHostClient().apply {
            respond = { throw RequestNotSentException("Connection refused") }
        }
        val engine = TransactionEngine(FakeCardReader(), hostClient)
        engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION)
        hostClient.respond = { HostResponse(approved = true) }

        engine.reset()
        assertEquals(TerminalState.Idle, engine.state.value)
        engine.start(amount = 2_000, type = TransactionType.AUTHORIZATION)

        assertEquals(TerminalState.Approved, engine.state.value)
        assertEquals(listOf("000001", "000002"), hostClient.requests.map { it.stan })
    }

    @Test
    fun `reset returns a finished transaction to Idle`() = runTest {
        val engine = TransactionEngine(FakeCardReader(), FakeHostClient())
        engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION)

        engine.reset()

        assertEquals(TerminalState.Idle, engine.state.value)
    }

    @Test
    fun `reset is ignored while a transaction is in progress`() = runTest {
        val hostResponse = CompletableDeferred<HostResponse>()
        val hostClient = FakeHostClient().apply { respond = { hostResponse.await() } }
        val engine = TransactionEngine(FakeCardReader(), hostClient)
        val transactionJob =
            launch { engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION) }
        runCurrent()

        engine.reset()

        assertEquals(TerminalState.Authorizing, engine.state.value)
        hostResponse.complete(HostResponse(approved = true))
        transactionJob.join()
        assertEquals(TerminalState.Approved, engine.state.value)
    }

    @Test
    fun `a second start is BUSY while a transaction is in progress`() = runTest {
        val hostResponse = CompletableDeferred<HostResponse>()
        val hostClient = FakeHostClient().apply { respond = { hostResponse.await() } }
        val engine = TransactionEngine(FakeCardReader(), hostClient)
        val first = async { engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION) }
        runCurrent()

        val second = async { engine.start(amount = 2_000, type = TransactionType.FINANCIAL) }
        runCurrent()
        hostResponse.complete(HostResponse(approved = true))

        assertEquals(CommandResult.BUSY, second.await())
        assertEquals(CommandResult.ACCEPTED, first.await())
        assertEquals(1, hostClient.requests.size)
    }

    @Test
    fun `start is BUSY while a result is still showing`() = runTest {
        val engine = TransactionEngine(FakeCardReader(), FakeHostClient())
        engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION)

        val result = engine.start(amount = 2_000, type = TransactionType.FINANCIAL)

        assertEquals(CommandResult.BUSY, result)
        assertEquals(TerminalState.Approved, engine.state.value)
    }

    @Test
    fun `each request carries the time it was sent, not the time the transaction started`() = runTest {
        val cardReader = FakeCardReader().apply {
            onRead = {
                delay(2.seconds)
                TEST_CARD
            }
        }
        val hostClient = FakeHostClient()
        val engine = TransactionEngine(cardReader, hostClient, VirtualClock(testScheduler))

        engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION)
        engine.reset()
        engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION)

        assertEquals(
            listOf(VirtualClock.START + 2.seconds, VirtualClock.START + 4.seconds),
            hostClient.requests.map { it.transmittedAt },
        )
    }

    @Test
    fun `host receives each transaction with its own STAN`() = runTest {
        val hostClient = FakeHostClient()
        val engine = TransactionEngine(FakeCardReader(), hostClient, VirtualClock(testScheduler))

        engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION)
        engine.reset()
        engine.start(amount = 6_000, type = TransactionType.FINANCIAL)

        val pan = "4111111111111111"
        assertEquals(
            listOf(
                HostRequest(
                    TransactionType.AUTHORIZATION,
                    stan = "000001",
                    transmittedAt = VirtualClock.START,
                    pan = pan,
                    amount = 1_000,
                ),
                HostRequest(
                    TransactionType.FINANCIAL,
                    stan = "000002",
                    transmittedAt = VirtualClock.START,
                    pan = pan,
                    amount = 6_000,
                ),
            ),
            hostClient.requests,
        )
    }

    @Test
    fun `the F padding on an odd-length PAN is not sent to Host`() = runTest {
        val card = CardData(listOf(Tlv(EmvTag.PAN, "378282246310005F")))
        val cardReader = FakeCardReader().apply { onRead = { card } }
        val hostClient = FakeHostClient()
        val engine = TransactionEngine(cardReader, hostClient)

        engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION)

        assertEquals("378282246310005", hostClient.requests.single().pan)
    }

    @Test
    fun `an unreadable card ends in CardReadFailed`() = runTest {
        val cardReader =
            FakeCardReader().apply { onRead = { throw CardReadException("Tap too short") } }
        val hostClient = FakeHostClient()
        val engine = TransactionEngine(cardReader, hostClient)

        val result = engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION)

        assertEquals(CommandResult.ACCEPTED, result)
        assertEquals(
            TerminalState.CardReadFailed(amount = 1_000, type = TransactionType.AUTHORIZATION),
            engine.state.value,
        )
        assertEquals(0, hostClient.requests.size)
    }

    @Test
    fun `a card with no PAN ends in CardReadFailed`() = runTest {
        val cardReader = FakeCardReader().apply { onRead = { CardData(emptyList()) } }
        val hostClient = FakeHostClient()
        val engine = TransactionEngine(cardReader, hostClient)

        engine.start(amount = 1_000, TransactionType.FINANCIAL)

        assertEquals(
            TerminalState.CardReadFailed(amount = 1_000, type = TransactionType.FINANCIAL),
            engine.state.value,
        )
        assertEquals(0, hostClient.requests.size)
    }

    @Test
    fun `retry after a failed card read completes the transaction`() = runTest {
        val cardReader =
            FakeCardReader().apply { onRead = { throw CardReadException("Tap too short") } }
        val hostClient = FakeHostClient()
        val engine = TransactionEngine(cardReader, hostClient, VirtualClock(testScheduler))
        engine.start(amount = 6_000, type = TransactionType.FINANCIAL)
        cardReader.onRead = { TEST_CARD }

        val result = engine.retry()

        assertEquals(CommandResult.ACCEPTED, result)
        assertEquals(TerminalState.Approved, engine.state.value)
        assertEquals(
            HostRequest(
                TransactionType.FINANCIAL,
                stan = "000001",
                transmittedAt = VirtualClock.START,
                pan = "4111111111111111",
                amount = 6_000,
            ),
            hostClient.requests.single(),
        )
    }

    @Test
    fun `retry does nothing when no card read has failed`() = runTest {
        val engine = TransactionEngine(FakeCardReader(), FakeHostClient())

        val result = engine.retry()

        assertEquals(CommandResult.NOT_APPLICABLE, result)
        assertEquals(TerminalState.Idle, engine.state.value)
    }

    @Test
    fun `reset does not abandon a transaction that is waiting for a retry`() = runTest {
        val cardReader =
            FakeCardReader().apply { onRead = { throw CardReadException("Tap too short") } }
        val engine = TransactionEngine(cardReader, FakeHostClient())
        engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION)

        engine.reset()

        assertEquals(
            TerminalState.CardReadFailed(
                amount = 1_000,
                type = TransactionType.AUTHORIZATION,
            ),
            engine.state.value,
        )
    }

    @Test
    fun `cancel abandons a failed card read and reset then returns to Idle`() = runTest {
        val cardReader =
            FakeCardReader().apply { onRead = { throw CardReadException("Tap too short") } }
        val engine = TransactionEngine(cardReader, FakeHostClient())
        engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION)

        val result = engine.cancel()

        assertEquals(CommandResult.ACCEPTED, result)
        assertEquals(TerminalState.Cancelled, engine.state.value)
        engine.reset()
        assertEquals(TerminalState.Idle, engine.state.value)
    }

    @Test
    fun `cancel does nothing when no transaction is in progress`() = runTest {
        val engine = TransactionEngine(FakeCardReader(), FakeHostClient())

        val result = engine.cancel()

        assertEquals(CommandResult.NOT_APPLICABLE, result)
        assertEquals(TerminalState.Idle, engine.state.value)
    }

    @Test
    fun `cancel during the card read ends in Cancelled without sending anything`() = runTest {
        var readInterrupted = false
        val cardReader = FakeCardReader().apply {
            onRead = {
                try {
                    awaitCancellation()
                } finally {
                    readInterrupted = true
                }
            }
        }
        val hostClient = FakeHostClient()
        val engine = TransactionEngine(cardReader, hostClient)
        val transactionDeferred = async { engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION) }
        runCurrent()

        val result = engine.cancel()
        runCurrent()

        assertEquals(CommandResult.ACCEPTED, result)
        assertEquals(TerminalState.Cancelled, engine.state.value)
        assertTrue(readInterrupted)
        assertEquals(CommandResult.ACCEPTED, transactionDeferred.await())
        assertEquals(emptyList(), hostClient.requests)
    }

    @Test
    fun `a card that arrives after cancel is not sent and leaves the next transaction alone`() = runTest {
        val lateCard = CompletableDeferred<CardData>()
        val nextCard = CompletableDeferred<CardData>()
        var reads = 0
        val cardReader = FakeCardReader().apply {
            onRead = {
                if (reads++ == 0) {
                    // A badly behaved reader: ignores the cancel and goes on waiting for its card
                    withContext(NonCancellable) { lateCard.await() }
                } else {
                    nextCard.await()
                }
            }
        }
        val hostClient = FakeHostClient()
        val engine = TransactionEngine(cardReader, hostClient)
        val first = async { engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION) }
        runCurrent()
        engine.cancel()
        engine.reset()
        val second = async { engine.start(amount = 2_000, type = TransactionType.FINANCIAL) }
        runCurrent()
        assertFalse(first.isCompleted, "the first read should still be waiting")

        lateCard.complete(TEST_CARD)
        runCurrent()

        assertEquals(CommandResult.ACCEPTED, first.await())
        assertIs<TerminalState.CardReading>(engine.state.value)
        assertEquals(emptyList(), hostClient.requests)

        nextCard.complete(TEST_CARD)
        second.await()
        assertEquals(2_000, hostClient.requests.single().amount)
    }

    @Test
    fun `a reader's own timeout is not mistaken for an operator cancel`() = runTest {
        val cardReader = FakeCardReader().apply { onRead = { withTimeout(5_000.milliseconds) { awaitCancellation() } } }
        val hostClient = FakeHostClient()
        val engine = TransactionEngine(cardReader, hostClient)

        assertFailsWith<TimeoutCancellationException> {
            engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION)
        }

        assertEquals(TerminalState.Cancelled, engine.state.value)
        assertEquals(emptyList(), hostClient.requests)
    }

    @Test
    fun `cancel just after the card is read ends in Cancelled without sending anything`() = runTest {
        val hostClient = FakeHostClient()
        val engine = TransactionEngine(FakeCardReader(), hostClient)
        var result: CommandResult? = null
        // Unconfined, so this runs as soon as the state changes, before the engine takes its next step
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            engine.state.first { it is TerminalState.CardPresented }
            result = engine.cancel()
        }

        engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION)

        assertEquals(CommandResult.ACCEPTED, result)
        assertEquals(TerminalState.Cancelled, engine.state.value)
        assertEquals(emptyList(), hostClient.requests)
    }

    @Test
    fun `cancel is refused once the request is sent and Host's answer still applies`() = runTest {
        val hostResponse = CompletableDeferred<HostResponse>()
        val hostClient = FakeHostClient().apply { respond = { hostResponse.await() } }
        val engine = TransactionEngine(FakeCardReader(), hostClient)
        val transactionDeferred = async { engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION) }
        runCurrent()

        val whileAuthorizing = engine.cancel()

        assertEquals(CommandResult.NOT_APPLICABLE, whileAuthorizing)
        assertEquals(TerminalState.Authorizing, engine.state.value)

        hostResponse.complete(HostResponse(approved = true))
        transactionDeferred.await()
        val afterApproval = engine.cancel()

        assertEquals(CommandResult.NOT_APPLICABLE, afterApproval)
        assertEquals(TerminalState.Approved, engine.state.value)
    }

    @Test
    fun `a reader that fails after cancel leaves the next transaction alone`() = runTest {
        val lateFailure = CompletableDeferred<CardData>()
        var reads = 0
        val cardReader = FakeCardReader().apply {
            onRead = {
                if (reads++ == 0) withContext(NonCancellable) { lateFailure.await() } else awaitCancellation()
            }
        }
        val engine = TransactionEngine(cardReader, FakeHostClient())
        val first = async { runCatching { engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION) } }
        runCurrent()
        engine.cancel()
        engine.reset()
        val second = launch { engine.start(amount = 2_000, type = TransactionType.FINANCIAL) }
        runCurrent()

        lateFailure.completeExceptionally(IllegalStateException("Reader hardware fault"))
        runCurrent()

        assertIs<IllegalStateException>(first.await().exceptionOrNull())
        assertIs<TerminalState.CardReading>(engine.state.value)
        second.cancel()
    }

    @Test
    fun `cancelling the caller during the card read ends in Cancelled`() = runTest {
        val cardReader = FakeCardReader().apply { onRead = { awaitCancellation() } }
        val hostClient = FakeHostClient()
        val engine = TransactionEngine(cardReader, hostClient)
        val transactionJob = launch {
            engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION)
        }
        runCurrent()

        transactionJob.cancelAndJoin()

        assertEquals(TerminalState.Cancelled, engine.state.value)
        assertEquals(0, hostClient.requests.size)
    }

    @Test
    fun `cancelling the caller after sending still applies Host's answer`() = runTest {
        val hostResponse = CompletableDeferred<HostResponse>()
        val hostClient = FakeHostClient().apply { respond = { hostResponse.await() } }
        val engine = TransactionEngine(FakeCardReader(), hostClient)
        val transactionJob = launch { engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION) }
        runCurrent()

        transactionJob.cancel()
        runCurrent()
        assertEquals(TerminalState.Authorizing, engine.state.value)

        hostResponse.complete(HostResponse(approved = true))
        transactionJob.join()
        assertEquals(TerminalState.Approved, engine.state.value)
        assertEquals(emptyList(), hostClient.reversals)
    }

    @Test
    fun `cancelling the caller after sending still reverses an unanswered request`() = runTest {
        val hostClient = FakeHostClient().apply {
            respond = { awaitCancellation() }
            acknowledge = { if (!it.repeat) awaitCancellation() }
        }
        val engine = TransactionEngine(FakeCardReader(), hostClient)
        val transactionJob = launch { engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION) }
        runCurrent()

        transactionJob.cancelAndJoin()

        assertEquals(TerminalState.Reversed, engine.state.value)
        assertEquals(15_000, currentTime, "the Host Timeout and one retry interval")
    }

    @Test
    fun `cancelling the caller just after the card is read ends in Cancelled without sending anything`() = runTest {
        val hostClient = FakeHostClient()
        val engine = TransactionEngine(FakeCardReader(), hostClient)
        val transactionJob = launch { engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION) }
        // Unconfined, so this runs as soon as the state changes, before the engine takes its next step
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            engine.state.first { it is TerminalState.CardPresented }
            transactionJob.cancel()
        }

        transactionJob.join()

        assertEquals(TerminalState.Cancelled, engine.state.value)
        assertEquals(emptyList(), hostClient.requests)
    }

    @Test
    fun `an unexpected reader error ends in Cancelled and still reaches the caller`() = runTest {
        val cardReader = FakeCardReader().apply { onRead = { error("Reader hardware fault") } }
        val engine = TransactionEngine(cardReader, FakeHostClient())

        assertFailsWith<IllegalStateException> {
            engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION)
        }

        assertEquals(TerminalState.Cancelled, engine.state.value)
    }

    @Test
    fun `a card with a empty or garbled PAN ends in CardReadFailed`() = runTest {
        for (badPan in listOf("", "FFFF", "f111A111")) {
            val card = CardData(listOf(Tlv(EmvTag.PAN, badPan)))
            val cardReader = FakeCardReader().apply { onRead = { card } }
            val hostClient = FakeHostClient()
            val engine = TransactionEngine(cardReader, hostClient)

            engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION)

            assertEquals(
                TerminalState.CardReadFailed(
                    amount = 1_000,
                    type = TransactionType.AUTHORIZATION,
                ),
                engine.state.value,
                "PAN '$badPan'",
            )
            assertEquals(0, hostClient.requests.size)
        }
    }

    @Test
    fun `an amount outside the allowed range is refused before the card is read`() = runTest {
        for (badAmount in listOf(0L, -500L, 1_000_000_000_000L)) {
            var cardReads = 0
            val cardReader = FakeCardReader().apply {
                onRead = {
                    cardReads++
                    TEST_CARD
                }
            }
            val engine = TransactionEngine(cardReader, FakeHostClient())

            val result = engine.start(amount = badAmount, type = TransactionType.AUTHORIZATION)

            assertEquals(CommandResult.INVALID_AMOUNT, result, "amount $badAmount")
            assertEquals(TerminalState.Idle, engine.state.value)
            assertEquals(0, cardReads)
        }
    }

    @Test
    fun `the smallest and largest allowed amounts are accepted`() = runTest {
        for (amount in listOf(1L, 999_999_999_999L)) {
            val engine = TransactionEngine(FakeCardReader(), FakeHostClient())

            val result = engine.start(amount = amount, type = TransactionType.AUTHORIZATION)

            assertEquals(CommandResult.ACCEPTED, result, "amount $amount")
        }
    }

    @Test
    fun `a card returned after cancellation is not sent to Host`() = runTest {
        val cardReader = FakeCardReader().apply {
            // A badly behaved reader: swallows the cancellation and hands back a card anyway
            onRead = {
                try {
                    awaitCancellation()
                } catch (_: CancellationException) {
                    TEST_CARD
                }
            }
        }
        val hostClient = FakeHostClient()
        val engine = TransactionEngine(cardReader, hostClient)
        val transactionJob =
            launch { engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION) }
        runCurrent()

        transactionJob.cancelAndJoin()

        assertEquals(TerminalState.Cancelled, engine.state.value)
        assertEquals(emptyList(), hostClient.requests)
    }
}
