package net.codesup.hardgraph.objectio.buffer

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.HexFormat
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ByteBufferObjectIoTest {
    @Test
    fun stringsAndReferencesMatchWireFormat() {
        val uuid = UUID.fromString("01234567-89ab-cdef-fedc-ba9876543210")
        val typeId = UUID.fromString("12345678-0000-0000-0000-000000000000")
        val openReference = OpenReference(typeId, uuid)
        val finalReference = FinalReference(uuid)
        val string = "é😀\u0000"
        val expected = HexFormat.of().parseHex(
            "00000007c3a9f09f988000" +
                "123456780000000000000000000000000123456789abcdeffedcba9876543210" +
                "0123456789abcdeffedcba9876543210"
        )

        val output = ByteBuffer.allocate(expected.size)
        val sink = ByteBufferDataSink(output)
        sink.putString(string)
            .putOpenReference(openReference)
            .putFinalReference(finalReference)
        assertEquals(expected.size, output.position())
        assertContentEquals(expected, output.array())

        val input = ByteBuffer.wrap(expected)
        val source = ByteBufferDataSource(input)
        assertEquals(string, source.getString())
        assertEquals(openReference, source.getOpenReference())
        assertEquals(finalReference, source.getFinalReference())
        assertEquals(0, input.remaining())
    }

    @Test
    fun nullableValuesPrefixTheirPayloadsWithOneByte() {
        val expected = HexFormat.of().parseHex("000100017856341201c3a9")
        val buffer = ByteBuffer.allocateDirect(expected.size).order(ByteOrder.LITTLE_ENDIAN)
        ByteBufferDataSink(buffer)
            .putNullableString(null)
            .putNullableBoolean(false)
            .putNullableUInt(0x12345678u)
            .putNullableBytes(byteArrayOf(0xc3.toByte(), 0xa9.toByte()))
        buffer.flip()

        val actual = ByteArray(buffer.remaining())
        buffer.get(buffer.position(), actual)
        assertContentEquals(expected, actual)

        val source = ByteBufferDataSource(buffer)
        assertNull(source.getNullableString())
        assertEquals(false, source.getNullableBoolean())
        assertEquals(0x12345678u, source.getNullableUInt())
        assertContentEquals(byteArrayOf(0xc3.toByte(), 0xa9.toByte()), source.getNullableBytes(2))
        assertEquals(0, buffer.remaining())
    }
}
