package net.codesup.hardgraph.objectio.stream

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.buffer.ByteBufferDataSink
import net.codesup.hardgraph.objectio.buffer.ByteBufferDataSource
import net.codesup.hardgraph.objectio.buffer.FinalReference
import net.codesup.hardgraph.objectio.buffer.OpenReference
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StreamObjectIoTest {
    @Test
    fun streamAndBigEndianBufferProduceAndConsumeTheSameBytes() {
        val stream = ByteArrayOutputStream()
        writeRecord(DataOutputDataSink(DataOutputStream(stream)))
        val streamBytes = stream.toByteArray()

        val buffer = ByteBuffer.allocate(streamBytes.size)
        writeRecord(ByteBufferDataSink(buffer))
        assertEquals(streamBytes.size, buffer.position())
        assertContentEquals(streamBytes, buffer.array())
        assertContentEquals(byteArrayOf(22, 33, 91), streamBytes.copyOfRange(0, 3))

        val input = ByteArrayInputStream(buffer.array())
        assertRecord(DataInputDataSource(DataInputStream(input)))
        assertEquals(-1, input.read())

        val wrappedStream = ByteBuffer.wrap(streamBytes)
        assertRecord(ByteBufferDataSource(wrappedStream))
        assertEquals(0, wrappedStream.remaining())
    }

    private fun writeRecord(sink: DataSink) {
        sink.putBytes(byteArrayOf(11, 22, 33, 44), 1, 2)
            .putByte(91)
            .putString("")
            .putNullableString("é😀\u0000")
            .putOpenReference(OpenReference(typeId, uuid))
            .putNullableFinalReference(FinalReference(uuid))
            .putNullableUuid(uuid)
            .putNullableBytes(null)
            .putNullableBytes(byteArrayOf(55, 66))
            .putNullableBoolean(false)
            .putChar('λ')
            .putUShort(UShort.MAX_VALUE)
            .putULong(ULong.MAX_VALUE)
            .putFloat(Float.fromBits(floatBits))
            .putDouble(Double.fromBits(doubleBits))
    }

    private fun assertRecord(source: DataSource) {
        val bytes = byteArrayOf(1, 2, 3, 4)
        source.getBytes(bytes, 1, 2)
        assertContentEquals(byteArrayOf(1, 22, 33, 4), bytes)
        assertEquals(91.toByte(), source.getByte())
        assertEquals("", source.getString())
        assertEquals("é😀\u0000", source.getNullableString())
        assertEquals(OpenReference(typeId, uuid), source.getOpenReference())
        assertEquals(FinalReference(uuid), source.getNullableFinalReference())
        assertEquals(uuid, source.getNullableUuid())
        assertNull(source.getNullableBytes(2))
        assertContentEquals(byteArrayOf(55, 66), source.getNullableBytes(2))
        assertEquals(false, source.getNullableBoolean())
        assertEquals('λ', source.getChar())
        assertEquals(UShort.MAX_VALUE, source.getUShort())
        assertEquals(ULong.MAX_VALUE, source.getULong())
        assertEquals(floatBits, source.getFloat().toRawBits())
        assertEquals(doubleBits, source.getDouble().toRawBits())
    }

    private val uuid = UUID.fromString("01234567-89ab-cdef-fedc-ba9876543210")
    private val typeId = UUID.fromString("12345678-0000-0000-0000-000000000000")
    private val floatBits = 0x7fc00001
    private val doubleBits = 0x7ff8000000000001L
}
