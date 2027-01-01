package host.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class AccountTransactionProcessorTest {

    private val knownPan = "4111111111111111"

    /** A request sent at a fixed time, for tests where the time doesn't matter. */
    private fun requestOf(
        type: TransactionType,
        stan: String,
        pan: String,
        amount: Long,
        advice: Boolean = false,
        repeat: Boolean = false,
    ) = TransactionRequest(
        type = type,
        stan = stan,
        transmittedAt = "0102153045",
        pan = pan,
        amount = amount,
        advice = advice,
        repeat = repeat,
    )

    @Test
    fun `approves an Authorization within the limit and holds the amount against the limit, not the balance`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 10_000L, limit = 5_000L)))
        val processor = AccountTransactionProcessor(accounts)
        val request = requestOf(
            type = TransactionType.AUTHORIZATION,
            stan = "000001",
            pan = knownPan,
            amount = 2_000L,
        )

        val response = processor.process(request)

        assertEquals(
            TransactionResponse(type = TransactionType.AUTHORIZATION, stan = "000001"),
            response,
        )
        assertEquals(Account(pan = knownPan, balance = 10_000L, limit = 3_000L), accounts.find(knownPan))
    }

    @Test
    fun `declines an Authorization over the limit with Insufficient Funds`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 10_000L, limit = 1_000L)))
        val processor = AccountTransactionProcessor(accounts)
        val request = requestOf(
            type = TransactionType.AUTHORIZATION,
            stan = "000002",
            pan = knownPan,
            amount = 2_000L,
        )

        val response = processor.process(request)

        assertEquals(
            TransactionResponse(
                type = TransactionType.AUTHORIZATION,
                stan = "000002",
                declineReason = DeclineReason.INSUFFICIENT_FUNDS,
            ),
            response,
        )
        assertEquals(1_000L, accounts.find(knownPan)?.limit)
        assertEquals(10_000L, accounts.find(knownPan)?.balance)
    }

    @Test
    fun `declines an Authorization for an unknown PAN with Invalid Account`() {
        val accounts = InMemoryAccountStore()
        val processor = AccountTransactionProcessor(accounts)
        val request = requestOf(
            type = TransactionType.AUTHORIZATION,
            stan = "000003",
            pan = "9999999999999999",
            amount = 500L,
        )

        val response = processor.process(request)

        assertEquals(
            TransactionResponse(
                type = TransactionType.AUTHORIZATION,
                stan = "000003",
                declineReason = DeclineReason.INVALID_ACCOUNT,
            ),
            response,
        )
    }

    @Test
    fun `an approved Authorization carries no decline reason`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 10_000L, limit = 5_000L)))
        val processor = AccountTransactionProcessor(accounts)
        val request = requestOf(
            type = TransactionType.AUTHORIZATION,
            stan = "000004",
            pan = knownPan,
            amount = 500L,
        )

        val response = processor.process(request)

        assertNull(response.declineReason)
    }

    @Test
    fun `approves a Financial within the balance and moves the amount against the balance, not the limit`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 10_000L, limit = 5_000L)))
        val processor = AccountTransactionProcessor(accounts)
        val request = requestOf(
            type = TransactionType.FINANCIAL,
            stan = "000005",
            pan = knownPan,
            amount = 2_000L,
        )

        val response = processor.process(request)

        assertEquals(
            TransactionResponse(type = TransactionType.FINANCIAL, stan = "000005"),
            response,
        )
        assertEquals(Account(pan = knownPan, balance = 8_000L, limit = 5_000L), accounts.find(knownPan))
    }

    @Test
    fun `declines a Financial over the balance with Insufficient Funds`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 1_000L, limit = 5_000L)))
        val processor = AccountTransactionProcessor(accounts)
        val request = requestOf(
            type = TransactionType.FINANCIAL,
            stan = "000006",
            pan = knownPan,
            amount = 2_000L,
        )

        val response = processor.process(request)

        assertEquals(
            TransactionResponse(
                type = TransactionType.FINANCIAL,
                stan = "000006",
                declineReason = DeclineReason.INSUFFICIENT_FUNDS,
            ),
            response,
        )
        assertEquals(1_000L, accounts.find(knownPan)?.balance)
        assertEquals(5_000L, accounts.find(knownPan)?.limit)
    }

    @Test
    fun `declines a Financial for an unknown PAN with Invalid Account`() {
        val accounts = InMemoryAccountStore()
        val processor = AccountTransactionProcessor(accounts)
        val request = requestOf(
            type = TransactionType.FINANCIAL,
            stan = "000007",
            pan = "9999999999999999",
            amount = 500L,
        )

        val response = processor.process(request)

        assertEquals(
            TransactionResponse(
                type = TransactionType.FINANCIAL,
                stan = "000007",
                declineReason = DeclineReason.INVALID_ACCOUNT,
            ),
            response,
        )
    }

    @Test
    fun `an approved Financial carries no decline reason`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 10_000L, limit = 5_000L)))
        val processor = AccountTransactionProcessor(accounts)
        val request = requestOf(
            type = TransactionType.FINANCIAL,
            stan = "000008",
            pan = knownPan,
            amount = 500L,
        )

        val response = processor.process(request)

        assertNull(response.declineReason)
    }

    @Test
    fun `a Reversal of an Authorization's STAN releases the Authorization, leaving the balance untouched`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 10_000L, limit = 5_000L)))
        val processor = AccountTransactionProcessor(accounts)
        processor.process(
            requestOf(type = TransactionType.AUTHORIZATION, stan = "000009", pan = knownPan, amount = 2_000L),
        )

        val response = processor.process(
            requestOf(type = TransactionType.REVERSAL, stan = "000009", pan = knownPan, amount = 2_000L),
        )

        assertEquals(TransactionResponse(type = TransactionType.REVERSAL, stan = "000009"), response)
        assertEquals(Account(pan = knownPan, balance = 10_000L, limit = 5_000L), accounts.find(knownPan))
    }

    @Test
    fun `a Reversal of a Financial's STAN restores the debited balance, leaving the limit untouched`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 10_000L, limit = 5_000L)))
        val processor = AccountTransactionProcessor(accounts)
        processor.process(
            requestOf(type = TransactionType.FINANCIAL, stan = "000010", pan = knownPan, amount = 2_000L),
        )

        val response = processor.process(
            requestOf(type = TransactionType.REVERSAL, stan = "000010", pan = knownPan, amount = 2_000L),
        )

        assertEquals(TransactionResponse(type = TransactionType.REVERSAL, stan = "000010"), response)
        assertEquals(Account(pan = knownPan, balance = 10_000L, limit = 5_000L), accounts.find(knownPan))
    }

    @Test
    fun `a Reversal carries no decline reason`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 10_000L, limit = 5_000L)))
        val processor = AccountTransactionProcessor(accounts)
        processor.process(
            requestOf(type = TransactionType.AUTHORIZATION, stan = "000011", pan = knownPan, amount = 2_000L),
        )

        val response = processor.process(
            requestOf(type = TransactionType.REVERSAL, stan = "000011", pan = knownPan, amount = 2_000L),
        )

        assertNull(response.declineReason)
    }

    @Test
    fun `a Reversal referencing an unknown STAN fails instead of silently succeeding`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 10_000L, limit = 5_000L)))
        val processor = AccountTransactionProcessor(accounts)

        assertFailsWith<IllegalArgumentException> {
            processor.process(
                requestOf(type = TransactionType.REVERSAL, stan = "999999", pan = knownPan, amount = 2_000L),
            )
        }
    }

    @Test
    fun `a Reversal of a declined Authorization's STAN fails since there is no hold to release`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 10_000L, limit = 1_000L)))
        val processor = AccountTransactionProcessor(accounts)
        processor.process(
            requestOf(type = TransactionType.AUTHORIZATION, stan = "000012", pan = knownPan, amount = 2_000L),
        )

        assertFailsWith<IllegalArgumentException> {
            processor.process(
                requestOf(type = TransactionType.REVERSAL, stan = "000012", pan = knownPan, amount = 2_000L),
            )
        }
    }

    @Test
    fun `a Reversal with an amount that doesn't match the recorded transaction fails instead of reversing the wrong amount`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 10_000L, limit = 5_000L)))
        val processor = AccountTransactionProcessor(accounts)
        processor.process(
            requestOf(type = TransactionType.AUTHORIZATION, stan = "000013", pan = knownPan, amount = 2_000L),
        )

        assertFailsWith<IllegalArgumentException> {
            processor.process(
                requestOf(type = TransactionType.REVERSAL, stan = "000013", pan = knownPan, amount = 9_999L),
            )
        }
        assertEquals(Account(pan = knownPan, balance = 10_000L, limit = 3_000L), accounts.find(knownPan))
    }

    @Test
    fun `a Financial Advice debits the balance the same way an online Financial does, leaving the limit untouched`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 10_000L, limit = 5_000L)))
        val processor = AccountTransactionProcessor(accounts)
        val request = requestOf(
            type = TransactionType.FINANCIAL,
            stan = "000015",
            pan = knownPan,
            amount = 2_000L,
            advice = true,
        )

        val response = processor.process(request)

        assertEquals(
            TransactionResponse(type = TransactionType.FINANCIAL, stan = "000015", advice = true),
            response,
        )
        assertEquals(Account(pan = knownPan, balance = 8_000L, limit = 5_000L), accounts.find(knownPan))
    }

    @Test
    fun `a Financial Advice that would push the balance negative is applied as-is instead of declining`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 1_000L, limit = 5_000L)))
        val processor = AccountTransactionProcessor(accounts)
        val request = requestOf(
            type = TransactionType.FINANCIAL,
            stan = "000016",
            pan = knownPan,
            amount = 2_000L,
            advice = true,
        )

        val response = processor.process(request)

        assertEquals(
            TransactionResponse(type = TransactionType.FINANCIAL, stan = "000016", advice = true),
            response,
        )
        assertEquals(Account(pan = knownPan, balance = -1_000L, limit = 5_000L), accounts.find(knownPan))
    }

    @Test
    fun `a Financial Advice for an unknown PAN fails instead of silently succeeding`() {
        val accounts = InMemoryAccountStore()
        val processor = AccountTransactionProcessor(accounts)
        val request = requestOf(
            type = TransactionType.FINANCIAL,
            stan = "000017",
            pan = "9999999999999999",
            amount = 500L,
            advice = true,
        )

        assertFailsWith<IllegalArgumentException> { processor.process(request) }
    }

    @Test
    fun `a Financial Advice carries no decline reason`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 10_000L, limit = 5_000L)))
        val processor = AccountTransactionProcessor(accounts)
        val request = requestOf(
            type = TransactionType.FINANCIAL,
            stan = "000018",
            pan = knownPan,
            amount = 500L,
            advice = true,
        )

        val response = processor.process(request)

        assertNull(response.declineReason)
    }

    @Test
    fun `Advice on a non-Financial type fails instead of being silently ignored`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 10_000L, limit = 5_000L)))
        val processor = AccountTransactionProcessor(accounts)
        val request = requestOf(
            type = TransactionType.AUTHORIZATION,
            stan = "000019",
            pan = knownPan,
            amount = 500L,
            advice = true,
        )

        assertFailsWith<IllegalArgumentException> { processor.process(request) }
    }

    @Test
    fun `a Reversal referencing a Financial Advice's STAN fails -- an Advice is repeated to recover, not reversed`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 10_000L, limit = 5_000L)))
        val processor = AccountTransactionProcessor(accounts)
        processor.process(
            requestOf(
                type = TransactionType.FINANCIAL,
                stan = "000020",
                pan = knownPan,
                amount = 2_000L,
                advice = true,
            ),
        )

        assertFailsWith<IllegalArgumentException> {
            processor.process(
                requestOf(type = TransactionType.REVERSAL, stan = "000020", pan = knownPan, amount = 2_000L),
            )
        }
        assertEquals(Account(pan = knownPan, balance = 8_000L, limit = 5_000L), accounts.find(knownPan))
    }

    @Test
    fun `a repeated Reversal re-acknowledges without releasing the Authorization's hold a second time`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 10_000L, limit = 5_000L)))
        val processor = AccountTransactionProcessor(accounts)
        processor.process(
            requestOf(type = TransactionType.AUTHORIZATION, stan = "000021", pan = knownPan, amount = 2_000L),
        )
        processor.process(
            requestOf(type = TransactionType.REVERSAL, stan = "000021", pan = knownPan, amount = 2_000L),
        )

        val response = processor.process(
            requestOf(
                type = TransactionType.REVERSAL,
                stan = "000021",
                pan = knownPan,
                amount = 2_000L,
                repeat = true,
            ),
        )

        assertEquals(TransactionResponse(type = TransactionType.REVERSAL, stan = "000021"), response)
        assertEquals(Account(pan = knownPan, balance = 10_000L, limit = 5_000L), accounts.find(knownPan))
    }

    @Test
    fun `a repeated Reversal re-acknowledges without restoring a Financial's balance a second time`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 10_000L, limit = 5_000L)))
        val processor = AccountTransactionProcessor(accounts)
        processor.process(
            requestOf(type = TransactionType.FINANCIAL, stan = "000022", pan = knownPan, amount = 2_000L),
        )
        processor.process(
            requestOf(type = TransactionType.REVERSAL, stan = "000022", pan = knownPan, amount = 2_000L),
        )

        val response = processor.process(
            requestOf(
                type = TransactionType.REVERSAL,
                stan = "000022",
                pan = knownPan,
                amount = 2_000L,
                repeat = true,
            ),
        )

        assertEquals(TransactionResponse(type = TransactionType.REVERSAL, stan = "000022"), response)
        assertEquals(Account(pan = knownPan, balance = 10_000L, limit = 5_000L), accounts.find(knownPan))
    }

    @Test
    fun `a second Reversal for an already-reversed STAN without the Repeat Indicator fails`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 10_000L, limit = 5_000L)))
        val processor = AccountTransactionProcessor(accounts)
        processor.process(
            requestOf(type = TransactionType.AUTHORIZATION, stan = "000023", pan = knownPan, amount = 2_000L),
        )
        processor.process(
            requestOf(type = TransactionType.REVERSAL, stan = "000023", pan = knownPan, amount = 2_000L),
        )

        assertFailsWith<IllegalArgumentException> {
            processor.process(
                requestOf(type = TransactionType.REVERSAL, stan = "000023", pan = knownPan, amount = 2_000L),
            )
        }
        assertEquals(Account(pan = knownPan, balance = 10_000L, limit = 5_000L), accounts.find(knownPan))
    }

    @Test
    fun `a repeated Financial Advice re-acknowledges without debiting the balance a second time`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 10_000L, limit = 5_000L)))
        val processor = AccountTransactionProcessor(accounts)
        processor.process(
            requestOf(
                type = TransactionType.FINANCIAL,
                stan = "000024",
                pan = knownPan,
                amount = 2_000L,
                advice = true,
            ),
        )

        val response = processor.process(
            requestOf(
                type = TransactionType.FINANCIAL,
                stan = "000024",
                pan = knownPan,
                amount = 2_000L,
                advice = true,
                repeat = true,
            ),
        )

        assertEquals(
            TransactionResponse(type = TransactionType.FINANCIAL, stan = "000024", advice = true),
            response,
        )
        assertEquals(Account(pan = knownPan, balance = 8_000L, limit = 5_000L), accounts.find(knownPan))
    }

    @Test
    fun `a second Financial Advice for an already-processed STAN without the Repeat Indicator fails`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 10_000L, limit = 5_000L)))
        val processor = AccountTransactionProcessor(accounts)
        processor.process(
            requestOf(
                type = TransactionType.FINANCIAL,
                stan = "000025",
                pan = knownPan,
                amount = 2_000L,
                advice = true,
            ),
        )

        assertFailsWith<IllegalArgumentException> {
            processor.process(
                requestOf(
                    type = TransactionType.FINANCIAL,
                    stan = "000025",
                    pan = knownPan,
                    amount = 2_000L,
                    advice = true,
                ),
            )
        }
        assertEquals(Account(pan = knownPan, balance = 8_000L, limit = 5_000L), accounts.find(knownPan))
    }

    @Test
    fun `a repeated Financial Advice with a mismatched amount fails instead of re-acknowledging the wrong transaction`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 10_000L, limit = 5_000L)))
        val processor = AccountTransactionProcessor(accounts)
        processor.process(
            requestOf(
                type = TransactionType.FINANCIAL,
                stan = "000026",
                pan = knownPan,
                amount = 2_000L,
                advice = true,
            ),
        )

        assertFailsWith<IllegalArgumentException> {
            processor.process(
                requestOf(
                    type = TransactionType.FINANCIAL,
                    stan = "000026",
                    pan = knownPan,
                    amount = 9_999L,
                    advice = true,
                    repeat = true,
                ),
            )
        }
        assertEquals(Account(pan = knownPan, balance = 8_000L, limit = 5_000L), accounts.find(knownPan))
    }

    @Test
    fun `Repeat Indicator on an Authorization fails instead of being silently ignored`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 10_000L, limit = 5_000L)))
        val processor = AccountTransactionProcessor(accounts)

        assertFailsWith<IllegalArgumentException> {
            processor.process(
                requestOf(
                    type = TransactionType.AUTHORIZATION,
                    stan = "000027",
                    pan = knownPan,
                    amount = 500L,
                    repeat = true,
                ),
            )
        }
    }

    @Test
    fun `Repeat Indicator on an online Financial fails instead of being silently ignored`() {
        val accounts = InMemoryAccountStore(listOf(Account(pan = knownPan, balance = 10_000L, limit = 5_000L)))
        val processor = AccountTransactionProcessor(accounts)

        assertFailsWith<IllegalArgumentException> {
            processor.process(
                requestOf(
                    type = TransactionType.FINANCIAL,
                    stan = "000028",
                    pan = knownPan,
                    amount = 500L,
                    repeat = true,
                ),
            )
        }
    }

    @Test
    fun `a Reversal with a PAN that doesn't match the recorded transaction fails instead of reversing the wrong account`() {
        val otherPan = "5555555555554444"
        val accounts = InMemoryAccountStore(
            listOf(
                Account(pan = knownPan, balance = 10_000L, limit = 5_000L),
                Account(pan = otherPan, balance = 10_000L, limit = 5_000L),
            ),
        )
        val processor = AccountTransactionProcessor(accounts)
        processor.process(
            requestOf(type = TransactionType.AUTHORIZATION, stan = "000014", pan = knownPan, amount = 2_000L),
        )

        assertFailsWith<IllegalArgumentException> {
            processor.process(
                requestOf(type = TransactionType.REVERSAL, stan = "000014", pan = otherPan, amount = 2_000L),
            )
        }
        assertEquals(Account(pan = knownPan, balance = 10_000L, limit = 3_000L), accounts.find(knownPan))
    }
}
