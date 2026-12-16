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

@OptIn(DelicateCoroutinesApi::class)
class TransactionEngineConcurrencyTest {

    @Test
    fun `cancel never overwrites a retry that has started`() =
        Lincheck.runConcurrentTest(invocations = 1_000) {
            var reads = 0
            var retried = false
            val reader = object : CardReader {
                override suspend fun readCard(): CardData {
                    if (reads++ == 0) throw CardReadException("First tap fails")
                    retried = true
                    awaitCancellation()
                }
            }
            val engine = TransactionEngine(reader, FakeHostClient())
            runBlocking { engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION) }

            val retry = thread {
                GlobalScope.launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) {
                    engine.retry()
                }
            }
            val cancel = thread { engine.cancel() }
            retry.join()
            cancel.join()

            val expected = if (retried) TerminalState.CardReading else TerminalState.Cancelled
            assertEquals(expected, engine.state.value)
        }

    @Test
    fun `a second reset never overwrites the next transaction`() =
        Lincheck.runConcurrentTest(invocations = 1_000) {
            var reads = 0
            val reader = object : CardReader {
                override suspend fun readCard(): CardData {
                    if (reads++ == 0) return TEST_CARD
                    awaitCancellation()
                }
            }
            val engine = TransactionEngine(reader, FakeHostClient())
            runBlocking { engine.start(amount = 1_000, type = TransactionType.AUTHORIZATION) }

            val doneButton = thread { engine.reset() }
            val autoTimeout = thread {
                engine.reset()
                GlobalScope.launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) {
                    engine.start(amount = 2_000, TransactionType.AUTHORIZATION)
                }
            }
            doneButton.join()
            autoTimeout.join()

            assertEquals(TerminalState.CardReading, engine.state.value)
        }
}