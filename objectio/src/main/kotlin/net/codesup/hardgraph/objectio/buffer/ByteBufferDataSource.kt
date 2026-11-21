package net.codesup.hardgraph.objectio.buffer

import net.codesup.hardgraph.objectio.DataSource
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.util.UUID

/**
 * Reads values in the format written by [ByteBufferDataSink] using the buffer's
 * current position and configured byte order.
 *
 * @author Mirko Klemm 2026-11-20
 */
class ByteBufferDataSource(private val buffer: ByteBuffer) : DataSource {
    override fun getBoolean(): Boolean = getByte() != 0.toByte()

    override fun getChar(): Char = buffer.getChar()
    override fun getLong(): Long = buffer.getLong()
    override fun getInt(): Int = buffer.getInt()
    override fun getShort(): Short = buffer.getShort()
    override fun getByte(): Byte = buffer.get()
    override fun getULong(): ULong = getLong().toULong()
    override fun getUInt(): UInt = getInt().toUInt()
    override fun getUShort(): UShort = getShort().toUShort()
    override fun getUByte(): UByte = getByte().toUByte()
    override fun getFloat(): Float = buffer.getFloat()
    override fun getDouble(): Double = buffer.getDouble()

    override fun getBytes(b: ByteArray, pos: Int, size: Int) = apply {
        buffer.get(b, pos, size)
    }

    override fun getString(): String {
        if (buffer.remaining() < Int.SIZE_BYTES) throw BufferUnderflowException()
        val size = buffer.getInt(buffer.position())
        require(size >= 0) { "Negative byte count: $size" }
        if (size > buffer.remaining() - Int.SIZE_BYTES) throw BufferUnderflowException()

        val bytes = ByteArray(size)
        buffer.position(buffer.position() + Int.SIZE_BYTES)
        getBytes(bytes)
        return String(bytes, Charsets.UTF_8)
    }

    override fun getOpenReference(): OpenReference {
        return OpenReference(getUuid(), getUuid())
    }

    override fun getFinalReference(): FinalReference {
        return FinalReference(getUuid())
    }

    override fun getNullableBoolean(): Boolean? = getNullable { getBoolean() }
    override fun getNullableChar(): Char? = getNullable { getChar() }
    override fun getNullableLong(): Long? = getNullable { getLong() }
    override fun getNullableInt(): Int? = getNullable { getInt() }
    override fun getNullableShort(): Short? = getNullable { getShort() }
    override fun getNullableByte(): Byte? = getNullable { getByte() }
    override fun getNullableULong(): ULong? = getNullable { getULong() }
    override fun getNullableUInt(): UInt? = getNullable { getUInt() }
    override fun getNullableUShort(): UShort? = getNullable { getUShort() }
    override fun getNullableUByte(): UByte? = getNullable { getUByte() }
    override fun getNullableFloat(): Float? = getNullable { getFloat() }
    override fun getNullableDouble(): Double? = getNullable { getDouble() }
    override fun getNullableString(): String? = getNullable { getString() }
    override fun getNullableBytes(size: Int): ByteArray? = getNullable {
        require(size >= 0) { "Negative byte count: $size" }
        if (size > buffer.remaining()) throw BufferUnderflowException()
        ByteArray(size).also { getBytes(it) }
    }
    override fun getNullableFinalReference(): FinalReference? = getNullable { getFinalReference() }
    override fun getNullableOpenReference(): OpenReference? = getNullable { getOpenReference() }

    override fun getUuid(): UUID = UUID(buffer.getLong(), buffer.getLong())
    override fun getNullableUuid(): UUID? = getNullable { getUuid() }

    private inline fun <T : Any> getNullable(getValue: () -> T): T? {
        val start = buffer.position()
        if (!getBoolean()) return null
        try {
            return getValue()
        } catch (error: BufferUnderflowException) {
            buffer.position(start)
            throw error
        }
    }
}
