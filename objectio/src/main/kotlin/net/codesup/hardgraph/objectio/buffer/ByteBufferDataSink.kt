package net.codesup.hardgraph.objectio.buffer

import net.codesup.hardgraph.objectio.DataSink
import java.nio.BufferOverflowException
import java.nio.ByteBuffer
import java.util.UUID

/**
 * Writes at the buffer's current position using its configured byte order.
 * Strings use UTF-8 and start with a 32-bit byte count.
 * Nullable values start with a single byte: 0 for null or 1 followed by the value.
 *
 * @author Mirko Klemm 2026-11-20
 */
class ByteBufferDataSink(private val buffer: ByteBuffer) : DataSink {
    override fun putBoolean(value: Boolean) = putByte(if (value) 1 else 0)

    override fun putChar(value: Char) = apply { buffer.putChar(value) }
    override fun putLong(value: Long) = apply { buffer.putLong(value) }
    override fun putInt(value: Int) = apply { buffer.putInt(value) }
    override fun putShort(value: Short) = apply { buffer.putShort(value) }
    override fun putByte(b: Byte) = apply { buffer.put(b) }
    override fun putULong(value: ULong) = putLong(value.toLong())
    override fun putUInt(value: UInt) = putInt(value.toInt())
    override fun putUShort(value: UShort) = putShort(value.toShort())
    override fun putUByte(b: UByte) = putByte(b.toByte())
    override fun putFloat(value: Float) = apply { buffer.putFloat(value) }
    override fun putDouble(value: Double) = apply { buffer.putDouble(value) }

    override fun putBytes(b: ByteArray, pos: Int, size: Int) = apply {
        buffer.put(b, pos, size)
    }

    override fun putString(value: String) = apply {
        val bytes = value.toByteArray(Charsets.UTF_8)
        if (bytes.size > buffer.remaining() - Int.SIZE_BYTES) throw BufferOverflowException()
        buffer.putInt(bytes.size)
        putBytes(bytes, 0, bytes.size)
    }

    override fun putOpenReference(reference: OpenReference) = apply {
        putUuid(reference.typeId)
        putUuid(reference.uuid)
    }

    override fun putFinalReference(reference: FinalReference) = apply {
        putUuid(reference.uuid)
    }

    override fun putNullableBoolean(value: Boolean?) = putNullable(value) { putBoolean(it) }
    override fun putNullableChar(value: Char?) = putNullable(value) { putChar(it) }
    override fun putNullableLong(value: Long?) = putNullable(value) { putLong(it) }
    override fun putNullableInt(value: Int?) = putNullable(value) { putInt(it) }
    override fun putNullableShort(value: Short?) = putNullable(value) { putShort(it) }
    override fun putNullableByte(b: Byte?) = putNullable(b) { putByte(it) }
    override fun putNullableULong(value: ULong?) = putNullable(value) { putULong(it) }
    override fun putNullableUInt(value: UInt?) = putNullable(value) { putUInt(it) }
    override fun putNullableUShort(value: UShort?) = putNullable(value) { putUShort(it) }
    override fun putNullableUByte(b: UByte?) = putNullable(b) { putUByte(it) }
    override fun putNullableFloat(value: Float?) = putNullable(value) { putFloat(it) }
    override fun putNullableDouble(value: Double?) = putNullable(value) { putDouble(it) }
    override fun putNullableString(value: String?) = putNullable(value) { putString(it) }
    override fun putNullableBytes(b: ByteArray?) = putNullable(b) { putBytes(it) }
    override fun putNullableFinalReference(b: FinalReference?) = putNullable(b) { putFinalReference(it) }
    override fun putNullableOpenReference(b: OpenReference?) = putNullable(b) { putOpenReference(it) }

    override fun putUuid(uuid: UUID): ByteBufferDataSink {
        buffer.putLong(uuid.mostSignificantBits)
        buffer.putLong(uuid.leastSignificantBits)
        return this
    }
    override fun putNullableUuid(uuid: UUID?) = putNullable(uuid) { putUuid(it) }

    private inline fun <T : Any> putNullable(value: T?, putValue: (T) -> Unit) = apply {
        val start = buffer.position()
        putBoolean(value != null)
        if (value != null) {
            try {
                putValue(value)
            } catch (error: BufferOverflowException) {
                buffer.position(start)
                throw error
            }
        }
    }
}
