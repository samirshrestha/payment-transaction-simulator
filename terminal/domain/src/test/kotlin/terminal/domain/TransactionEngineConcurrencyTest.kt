package terminal.domain

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.jetbrains.lincheck.Lincheck
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

@OptIn(DelicateCoroutinesApi::class)
class TransactionEngineConcurrencyTest {

    @Test
    fun `cancel racing a retry always cancels the transaction`() = Lincheck.runConcurrentTest(invocations = 1_000) {
        var reads = 0
        val reader = object : CardReader {
            override suspend fun readCard(): CardData {
                if (reads++ == 0) throw CardReadException("First tap fails")
                awaitCancellation()
            }
        }
        val engine = TransactionEngine(reader, FakeHostClient())
        runBlocking { engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION) }
        var result: CommandResult? = null

        val retry = thread {
            GlobalScope.launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) {
                engine.retry()
            }
        }
        val cancel = thread { result = engine.cancel() }
        retry.join()
        cancel.join()

        assertEquals(CommandResult.ACCEPTED, result)
        assertEquals(TerminalState.Cancelled, engine.state.value)
    }

    @Test
    fun `a second reset never overwrites the next transaction`() = Lincheck.runConcurrentTest(invocations = 1_000) {
        var reads = 0
        val reader = object : CardReader {
            override suspend fun readCard(): CardData {
                if (reads++ == 0) throw CardReadException("First tap fails")
                awaitCancellation()
            }
        }
        val engine = TransactionEngine(reader, FakeHostClient())
        // Finishes without calling Host: Lincheck takes the Host Timeout's timer thread for a hang
        runBlocking { engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION) }
        engine.cancel()

        val doneButton = thread { engine.reset() }
        val autoTimeout = thread {
            engine.reset()
            GlobalScope.launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) {
                engine.start(amount = 2_000, TransactionType.AUTHORIZATION)
            }
        }
        doneButton.join()
        autoTimeout.join()

        assertIs<TerminalState.CardReading>(engine.state.value)
    }
}
