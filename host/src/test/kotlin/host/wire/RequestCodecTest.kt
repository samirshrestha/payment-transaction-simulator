package host.wire

import host.domain.TransactionRequest
import host.domain.TransactionType
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RequestCodecTest {

    @Test
    fun `decodes a well-formed Authorization request`() {
        val mti = "0100".toByteArray(Charsets.US_ASCII)
        val bitmap = byteArrayOf(0x52, 0x20, 0, 0, 0, 0, 0, 0) // DE2, DE4, DE7, DE11 present
        val pan = "164111111111111111".toByteArray(Charsets.US_ASCII) // LLVAR: 16-digit PAN
        val amount = "000000012345".toByteArray(Charsets.US_ASCII) // $123.45 in minor units
        val transmittedAt = "0102153045".toByteArray(Charsets.US_ASCII)
        val stan = "000001".toByteArray(Charsets.US_ASCII)
        val message = mti + bitmap + pan + amount + transmittedAt + stan

        val request = RequestCodec.decode(message)

        assertEquals(
            TransactionRequest(
                type = TransactionType.AUTHORIZATION,
                stan = "000001",
                transmittedAt = "0102153045",
                pan = "4111111111111111",
                amount = 12345L,
            ),
            request,
        )
    }

    @Test
    fun `encodes a Financial request onto the wire`() {
        val request = TransactionRequest(
            type = TransactionType.FINANCIAL,
            stan = "000042",
            transmittedAt = "0102153045",
            pan = "5555555555554444",
            amount = 500L,
        )

        val encoded = RequestCodec.encode(request)

        val expectedMti = "0200".toByteArray(Charsets.US_ASCII)
        val expectedBitmap = byteArrayOf(0x52, 0x20, 0, 0, 0, 0, 0, 0)
        val expectedPan = "165555555555554444".toByteArray(Charsets.US_ASCII)
        val expectedAmount = "000000000500".toByteArray(Charsets.US_ASCII)
        val expectedTransmittedAt = "0102153045".toByteArray(Charsets.US_ASCII)
        val expectedStan = "000042".toByteArray(Charsets.US_ASCII)
        val expected = expectedMti + expectedBitmap + expectedPan + expectedAmount +
            expectedTransmittedAt + expectedStan

        assertContentEquals(expected, encoded)
    }

    @Test
    fun `encode the transmission date and time between the amount and the STAN`() {
        val request = TransactionRequest(
            type = TransactionType.FINANCIAL,
            stan = "000042",
            transmittedAt = "0102153045",
            pan = "4111111111111111",
            amount = 500L,
        )

        val encoded = RequestCodec.encode(request)

        val mti = "0200".toByteArray(Charsets.US_ASCII)
        val bitmap = byteArrayOf(0x52, 0x20, 0, 0, 0, 0, 0, 0) // DE2, DE4, DE7, DE11 present
        val pan = "164111111111111111".toByteArray(Charsets.US_ASCII)
        val amount = "000000000500".toByteArray(Charsets.US_ASCII)
        val transmittedAt = "0102153045".toByteArray(Charsets.US_ASCII) // 2 January, 15:30:45
        val stan = "000042".toByteArray(Charsets.US_ASCII)
        assertContentEquals(mti + bitmap + pan + amount + transmittedAt + stan, encoded)
    }

    @Test
    fun `refuses to encode a transmission date and time that isn't real`() {
        val request = TransactionRequest(
            type = TransactionType.FINANCIAL,
            stan = "000042",
            transmittedAt = "0102153045",
            pan = "4111111111111111",
            amount = 500L,
        )

        for (invalid in listOf("010215304", "01021530456", "01021530AB", "1301153045", "0230153045", "0102240000")) {
            assertFailsWith<IllegalArgumentException>("'$invalid' should be refused") {
                RequestCodec.encode(request.copy(transmittedAt = invalid))
            }
        }
    }

    @Test
    fun `refuses to decode a transmission date and time that isn't real`() {
        val mti = "0200".toByteArray(Charsets.US_ASCII)
        val bitmap = byteArrayOf(0x52, 0x20, 0, 0, 0, 0, 0, 0) // DE2, DE4, DE7, DE11 present
        val panAndAmount = "164111111111111111000000000500".toByteArray(Charsets.US_ASCII)
        val stan = "000042".toByteArray(Charsets.US_ASCII)

        for (invalid in listOf("01021530AB", "1301153045", "0230153045", "0102240000")) {
            val message = mti + bitmap + panAndAmount + invalid.toByteArray(Charsets.US_ASCII) + stan
            assertFailsWith<IllegalArgumentException>("'$invalid' should be refused") { RequestCodec.decode(message) }
        }
    }

    @Test
    fun `refuses to decode a request without a transmission date and time`() {
        val mti = "0200".toByteArray(Charsets.US_ASCII)
        val bitmap = byteArrayOf(0x50, 0x20, 0, 0, 0, 0, 0, 0) // DE2, DE4, DE11 present
        val panAndAmount = "164111111111111111000000000500".toByteArray(Charsets.US_ASCII)
        val stan = "000042".toByteArray(Charsets.US_ASCII)

        assertFailsWith<IllegalArgumentException> { RequestCodec.decode(mti + bitmap + panAndAmount + stan) }
    }

    @Test
    fun `accepts 29 February as a transmission date`() {
        val request = TransactionRequest(
            type = TransactionType.FINANCIAL,
            stan = "000042",
            transmittedAt = "0229153045",
            pan = "4111111111111111",
            amount = 500L,
        )

        assertEquals(request, RequestCodec.decode(RequestCodec.encode(request)))
    }

    @Test
    fun `refuses to encode a STAN that doesn't fit the fixed 6-digit field`() {
        val request = TransactionRequest(
            type = TransactionType.AUTHORIZATION,
            stan = "1234567",
            transmittedAt = "0102153045",
            pan = "4111111111111111",
            amount = 100L,
        )

        assertFailsWith<IllegalArgumentException> { RequestCodec.encode(request) }
    }

    @Test
    fun `refuses to encode Amount that exceeds 12-digit`() {
        val request = TransactionRequest(
            type = TransactionType.AUTHORIZATION,
            stan = "123456",
            transmittedAt = "0102153045",
            pan = "4111111111111111",
            amount = 1_000_000_000_000L,
        )

        assertFailsWith<IllegalArgumentException> { RequestCodec.encode(request) }
    }

    @Test
    fun `encodes Amount 999_999_999_999`() {
        val request = TransactionRequest(
            type = TransactionType.FINANCIAL,
            stan = "000042",
            transmittedAt = "0102153045",
            pan = "5555555555554444",
            amount = 999_999_999_999,
        )

        val encoded = RequestCodec.encode(request)

        val expectedMti = "0200".toByteArray(Charsets.US_ASCII)
        val expectedBitmap = byteArrayOf(0x52, 0x20, 0, 0, 0, 0, 0, 0)
        val expectedPan = "165555555555554444".toByteArray(Charsets.US_ASCII)
        val expectedAmount = "999999999999".toByteArray(Charsets.US_ASCII)
        val expectedTransmittedAt = "0102153045".toByteArray(Charsets.US_ASCII)
        val expectedStan = "000042".toByteArray(Charsets.US_ASCII)
        val expected = expectedMti + expectedBitmap + expectedPan + expectedAmount +
            expectedTransmittedAt + expectedStan

        assertContentEquals(expected, encoded)
    }

    @Test
    fun `encodes a Financial Advice request with a distinct MTI from the online Financial request`() {
        val request = TransactionRequest(
            type = TransactionType.FINANCIAL,
            stan = "000042",
            transmittedAt = "0102153045",
            pan = "5555555555554444",
            amount = 500L,
            advice = true,
        )

        val encoded = RequestCodec.encode(request)

        val expectedMti = "0220".toByteArray(Charsets.US_ASCII)
        val expectedBitmap = byteArrayOf(0x52, 0x20, 0, 0, 0, 0, 0, 0)
        val expectedPan = "165555555555554444".toByteArray(Charsets.US_ASCII)
        val expectedAmount = "000000000500".toByteArray(Charsets.US_ASCII)
        val expectedTransmittedAt = "0102153045".toByteArray(Charsets.US_ASCII)
        val expectedStan = "000042".toByteArray(Charsets.US_ASCII)
        val expected = expectedMti + expectedBitmap + expectedPan + expectedAmount +
            expectedTransmittedAt + expectedStan

        assertContentEquals(expected, encoded)
    }

    @Test
    fun `decodes a well-formed Financial Advice request`() {
        val mti = "0220".toByteArray(Charsets.US_ASCII)
        val bitmap = byteArrayOf(0x52, 0x20, 0, 0, 0, 0, 0, 0) // DE2, DE4, DE7, DE11 present
        val pan = "165555555555554444".toByteArray(Charsets.US_ASCII)
        val amount = "000000000500".toByteArray(Charsets.US_ASCII)
        val transmittedAt = "0102153045".toByteArray(Charsets.US_ASCII)
        val stan = "000042".toByteArray(Charsets.US_ASCII)
        val message = mti + bitmap + pan + amount + transmittedAt + stan

        val request = RequestCodec.decode(message)

        assertEquals(
            TransactionRequest(
                type = TransactionType.FINANCIAL,
                stan = "000042",
                transmittedAt = "0102153045",
                pan = "5555555555554444",
                amount = 500L,
                advice = true,
            ),
            request,
        )
    }

    @Test
    fun `round-trips a Financial Advice request through encode and decode`() {
        val request = TransactionRequest(
            type = TransactionType.FINANCIAL,
            stan = "000043",
            transmittedAt = "0102153045",
            pan = "5555555555554444",
            amount = 500L,
            advice = true,
        )

        val decoded = RequestCodec.decode(RequestCodec.encode(request))

        assertEquals(request, decoded)
    }

    @Test
    fun `encodes a repeated Reversal request with a distinct MTI from the original`() {
        val request = TransactionRequest(
            type = TransactionType.REVERSAL,
            stan = "000042",
            transmittedAt = "0102153045",
            pan = "5555555555554444",
            amount = 500L,
            repeat = true,
        )

        val encoded = RequestCodec.encode(request)

        val expectedMti = "0401".toByteArray(Charsets.US_ASCII)
        val expectedBitmap = byteArrayOf(0x52, 0x20, 0, 0, 0, 0, 0, 0)
        val expectedPan = "165555555555554444".toByteArray(Charsets.US_ASCII)
        val expectedAmount = "000000000500".toByteArray(Charsets.US_ASCII)
        val expectedTransmittedAt = "0102153045".toByteArray(Charsets.US_ASCII)
        val expectedStan = "000042".toByteArray(Charsets.US_ASCII)
        val expected = expectedMti + expectedBitmap + expectedPan + expectedAmount +
            expectedTransmittedAt + expectedStan

        assertContentEquals(expected, encoded)
    }

    @Test
    fun `decodes a well-formed repeated Reversal request`() {
        val mti = "0401".toByteArray(Charsets.US_ASCII)
        val bitmap = byteArrayOf(0x52, 0x20, 0, 0, 0, 0, 0, 0) // DE2, DE4, DE7, DE11 present
        val pan = "165555555555554444".toByteArray(Charsets.US_ASCII)
        val amount = "000000000500".toByteArray(Charsets.US_ASCII)
        val transmittedAt = "0102153045".toByteArray(Charsets.US_ASCII)
        val stan = "000042".toByteArray(Charsets.US_ASCII)
        val message = mti + bitmap + pan + amount + transmittedAt + stan

        val request = RequestCodec.decode(message)

        assertEquals(
            TransactionRequest(
                type = TransactionType.REVERSAL,
                stan = "000042",
                transmittedAt = "0102153045",
                pan = "5555555555554444",
                amount = 500L,
                repeat = true,
            ),
            request,
        )
    }

    @Test
    fun `round-trips a repeated Financial Advice request through encode and decode`() {
        val request = TransactionRequest(
            type = TransactionType.FINANCIAL,
            stan = "000043",
            transmittedAt = "0102153045",
            pan = "5555555555554444",
            amount = 500L,
            advice = true,
            repeat = true,
        )

        val decoded = RequestCodec.decode(RequestCodec.encode(request))

        assertEquals(request, decoded)
    }

    @Test
    fun `refuses to encode Repeat Indicator on an Authorization request`() {
        val request = TransactionRequest(
            type = TransactionType.AUTHORIZATION,
            stan = "000001",
            transmittedAt = "0102153045",
            pan = "4111111111111111",
            amount = 100L,
            repeat = true,
        )

        assertFailsWith<IllegalArgumentException> { RequestCodec.encode(request) }
    }

    @Test
    fun `refuses to encode Repeat Indicator on an online Financial request`() {
        val request = TransactionRequest(
            type = TransactionType.FINANCIAL,
            stan = "000001",
            transmittedAt = "0102153045",
            pan = "4111111111111111",
            amount = 100L,
            repeat = true,
        )

        assertFailsWith<IllegalArgumentException> { RequestCodec.encode(request) }
    }

    @Test
    fun `refuses to decode a Repeat-flagged MTI for an Authorization class digit`() {
        val mti = "0101".toByteArray(Charsets.US_ASCII) // Authorization class digit, repeat origin digit
        val bitmap = byteArrayOf(0x52, 0x20, 0, 0, 0, 0, 0, 0) // DE2, DE4, DE7, DE11 present
        val pan = "164111111111111111".toByteArray(Charsets.US_ASCII)
        val amount = "000000012345".toByteArray(Charsets.US_ASCII)
        val transmittedAt = "0102153045".toByteArray(Charsets.US_ASCII)
        val stan = "000001".toByteArray(Charsets.US_ASCII)
        val message = mti + bitmap + pan + amount + transmittedAt + stan

        assertFailsWith<IllegalArgumentException> { RequestCodec.decode(message) }
    }

    @Test
    fun `refuses to decode an Advice-flagged MTI for a non-Financial class digit`() {
        val mti = "0120".toByteArray(Charsets.US_ASCII) // Authorization class digit, Advice function digit
        val bitmap = byteArrayOf(0x52, 0x20, 0, 0, 0, 0, 0, 0) // DE2, DE4, DE7, DE11 present
        val pan = "164111111111111111".toByteArray(Charsets.US_ASCII)
        val amount = "000000012345".toByteArray(Charsets.US_ASCII)
        val transmittedAt = "0102153045".toByteArray(Charsets.US_ASCII)
        val stan = "000001".toByteArray(Charsets.US_ASCII)
        val message = mti + bitmap + pan + amount + transmittedAt + stan

        assertFailsWith<IllegalArgumentException> { RequestCodec.decode(message) }
    }

    @Test
    fun `refuses to encode Advice on a non-Financial request`() {
        val request = TransactionRequest(
            type = TransactionType.AUTHORIZATION,
            stan = "000001",
            transmittedAt = "0102153045",
            pan = "4111111111111111",
            amount = 100L,
            advice = true,
        )

        assertFailsWith<IllegalArgumentException> { RequestCodec.encode(request) }
    }

    @Test
    fun `refuses to decode Authorization request with bad-MTI`() {
        val mti = "0110".toByteArray(Charsets.US_ASCII)
        val bitmap = byteArrayOf(0x52, 0x20, 0, 0, 0, 0, 0, 0) // DE2, DE4, DE7, DE11 present
        val pan = "164111111111111111".toByteArray(Charsets.US_ASCII) // LLVAR: 16-digit PAN
        val amount = "000000012345".toByteArray(Charsets.US_ASCII) // $123.45 in minor units
        val transmittedAt = "0102153045".toByteArray(Charsets.US_ASCII)
        val stan = "000001".toByteArray(Charsets.US_ASCII)
        val message = mti + bitmap + pan + amount + transmittedAt + stan

        assertFailsWith<IllegalArgumentException> { RequestCodec.decode(message) }
    }

    @Test
    fun `refuses to decode Financial request with unexpected field(s)`() {
        val mti = "0200".toByteArray(Charsets.US_ASCII)
        val bitmap = byteArrayOf(0x52, 0x30, 0, 0, 0, 0, 0, 0) // DE12 present as well
        val pan = "164111111111111111".toByteArray(Charsets.US_ASCII) // LLVAR: 16-digit PAN
        val amount = "000000012345".toByteArray(Charsets.US_ASCII) // $123.45 in minor units
        val transmittedAt = "0102153045".toByteArray(Charsets.US_ASCII)
        val stan = "000001".toByteArray(Charsets.US_ASCII)
        val localTime = "153045".toByteArray(Charsets.US_ASCII) // DE12
        val message = mti + bitmap + pan + amount + transmittedAt + stan + localTime

        assertFailsWith<IllegalArgumentException> { RequestCodec.decode(message) }
    }

    @Test
    fun `refuses to encode a PAN containing non-ASCII characters`() {
        // Emoji is 2 UTF-16 code units but encodes to a single '?' byte in US_ASCII -- .length
        // (16) wouldn't match the actual encoded byte count, corrupting the LLVAR length prefix.
        val request = TransactionRequest(
            type = TransactionType.AUTHORIZATION,
            stan = "000001",
            transmittedAt = "0102153045",
            pan = "🎉11111111111111",
            amount = 100L,
        )

        assertFailsWith<IllegalArgumentException> { RequestCodec.encode(request) }
    }

    @Test
    fun `refuses to encode a non-numeric STAN`() {
        val request = TransactionRequest(
            type = TransactionType.AUTHORIZATION,
            stan = "12a456",
            transmittedAt = "0102153045",
            pan = "4111111111111111",
            amount = 100L,
        )

        assertFailsWith<IllegalArgumentException> { RequestCodec.encode(request) }
    }

    @Test
    fun `refuses to decode a request with a non-numeric PAN`() {
        val mti = "0100".toByteArray(Charsets.US_ASCII)
        val bitmap = byteArrayOf(0x52, 0x20, 0, 0, 0, 0, 0, 0) // DE2, DE4, DE7, DE11 present
        val pan = "16111111111111111X".toByteArray(Charsets.US_ASCII) // LLVAR: 16 chars, last one non-digit
        val amount = "000000012345".toByteArray(Charsets.US_ASCII)
        val transmittedAt = "0102153045".toByteArray(Charsets.US_ASCII)
        val stan = "000001".toByteArray(Charsets.US_ASCII)
        val message = mti + bitmap + pan + amount + transmittedAt + stan

        assertFailsWith<IllegalArgumentException> { RequestCodec.decode(message) }
    }

    @Test
    fun `refuses to decode a request with a negative amount`() {
        val mti = "0100".toByteArray(Charsets.US_ASCII)
        val bitmap = byteArrayOf(0x52, 0x20, 0, 0, 0, 0, 0, 0) // DE2, DE4, DE7, DE11 present
        val pan = "164111111111111111".toByteArray(Charsets.US_ASCII)
        // 12 bytes: sign + 11 digits; toLong() alone would accept this
        val amount = "-00000012345".toByteArray(Charsets.US_ASCII)
        val transmittedAt = "0102153045".toByteArray(Charsets.US_ASCII)
        val stan = "000001".toByteArray(Charsets.US_ASCII)
        val message = mti + bitmap + pan + amount + transmittedAt + stan

        assertFailsWith<IllegalArgumentException> { RequestCodec.decode(message) }
    }

    @Test
    fun `refuses to decode a request with a non-numeric STAN`() {
        val mti = "0100".toByteArray(Charsets.US_ASCII)
        val bitmap = byteArrayOf(0x52, 0x20, 0, 0, 0, 0, 0, 0) // DE2, DE4, DE7, DE11 present
        val pan = "164111111111111111".toByteArray(Charsets.US_ASCII)
        val amount = "000000012345".toByteArray(Charsets.US_ASCII)
        val transmittedAt = "0102153045".toByteArray(Charsets.US_ASCII)
        val stan = "12a456".toByteArray(Charsets.US_ASCII)
        val message = mti + bitmap + pan + amount + transmittedAt + stan

        assertFailsWith<IllegalArgumentException> { RequestCodec.decode(message) }
    }

    @Test
    fun `refuses to decode a well-formed request with trailing bytes appended`() {
        val mti = "0100".toByteArray(Charsets.US_ASCII)
        val bitmap = byteArrayOf(0x52, 0x20, 0, 0, 0, 0, 0, 0) // DE2, DE4, DE7, DE11 present
        val pan = "164111111111111111".toByteArray(Charsets.US_ASCII)
        val amount = "000000012345".toByteArray(Charsets.US_ASCII)
        val transmittedAt = "0102153045".toByteArray(Charsets.US_ASCII)
        val stan = "000001".toByteArray(Charsets.US_ASCII)
        val trailingGarbage = "EXTRA".toByteArray(Charsets.US_ASCII)
        val message = mti + bitmap + pan + amount + transmittedAt + stan + trailingGarbage

        assertFailsWith<IllegalArgumentException> { RequestCodec.decode(message) }
    }

    @Test
    fun `refuses to decode a request truncated before the PAN length prefix`() {
        val message = "0100".toByteArray(Charsets.US_ASCII) // MTI only, missing bitmap and beyond

        assertFailsWith<IllegalArgumentException> { RequestCodec.decode(message) }
    }

    @Test
    fun `refuses to decode a request truncated mid-STAN`() {
        val mti = "0100".toByteArray(Charsets.US_ASCII)
        val bitmap = byteArrayOf(0x52, 0x20, 0, 0, 0, 0, 0, 0) // DE2, DE4, DE7, DE11 present
        val pan = "164111111111111111".toByteArray(Charsets.US_ASCII)
        val amount = "000000012345".toByteArray(Charsets.US_ASCII)
        val transmittedAt = "0102153045".toByteArray(Charsets.US_ASCII)
        val truncatedStan = "0000".toByteArray(Charsets.US_ASCII) // STAN cut short: 4 of 6 bytes
        val message = mti + bitmap + pan + amount + transmittedAt + truncatedStan

        assertFailsWith<IllegalArgumentException> { RequestCodec.decode(message) }
    }

    @Test
    fun `refuses to decode a request with a negative PAN length prefix`() {
        // "-1" parses to panLength -1 via toInt(), making the expected-length arithmetic
        // land on 41 bytes -- crafted here so the length check alone wouldn't catch it.
        val mti = "0100".toByteArray(Charsets.US_ASCII)
        val bitmap = byteArrayOf(0x52, 0x20, 0, 0, 0, 0, 0, 0) // DE2, DE4, DE7, DE11 present
        val panLengthPrefix = "-1".toByteArray(Charsets.US_ASCII)
        val rest = ByteArray(27) // 14 (header) + 27 = 41 bytes total
        val message = mti + bitmap + panLengthPrefix + rest

        assertFailsWith<IllegalArgumentException> { RequestCodec.decode(message) }
    }

    @Test
    fun `refuses to decode a request with a zero-length PAN prefix`() {
        val mti = "0100".toByteArray(Charsets.US_ASCII)
        val bitmap = byteArrayOf(0x52, 0x20, 0, 0, 0, 0, 0, 0) // DE2, DE4, DE7, DE11 present
        val panLengthPrefix = "00".toByteArray(Charsets.US_ASCII)
        val amount = "000000012345".toByteArray(Charsets.US_ASCII)
        val transmittedAt = "0102153045".toByteArray(Charsets.US_ASCII)
        val stan = "000001".toByteArray(Charsets.US_ASCII)
        val message = mti + bitmap + panLengthPrefix + amount + transmittedAt + stan

        assertFailsWith<IllegalArgumentException> { RequestCodec.decode(message) }
    }
}
