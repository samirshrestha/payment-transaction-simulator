package terminal.domain

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class TransactionEngineTest {


    /** Collects every state the engine passes through, starting with the current one. */
    @OptIn(ExperimentalCoroutinesApi::class)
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
                TerminalState.Idle,
                TerminalState.CardReading,
                TerminalState.CardPresented,
                TerminalState.Authorizing,
                TerminalState.Approved,
            ),
            states,
        )
    }
}