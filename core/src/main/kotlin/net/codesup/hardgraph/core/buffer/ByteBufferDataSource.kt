/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.buffer

import net.codesup.hardgraph.core.DataSource
import net.codesup.hardgraph.core.InvalidRecordLengthException
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.util.UUID

/**
 * Reads values in the format written by [ByteBufferDataSink] using the buffer's
 * current position and configured byte order.
 *
 * @author Mirko Klemm 2026-11-20
 *
 * @param buffer Source buffer. Reads advance its position using its current byte order.
 */
class ByteBufferDataSource(private val buffer: ByteBuffer) : DataSource {
    /**
     * Reads from the start of [bytes] using a big-endian buffer backed by that array.
     *
     * @param bytes Array backing the source, initially positioned at its first byte.
     */
    constructor(bytes: ByteArray) : this(ByteBuffer.wrap(bytes))

    /** Number of bytes between the current position and the buffer limit. */
    val remaining: Int get() = buffer.remaining()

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

    override fun getByteArray(): ByteArray {
        if (buffer.remaining() < Int.SIZE_BYTES) throw BufferUnderflowException()
        val size = buffer.getInt(buffer.position())
        if (size < 0) throw InvalidRecordLengthException("Negative byte count: $size")
        if (size > buffer.remaining() - Int.SIZE_BYTES) throw BufferUnderflowException()

        val bytes = ByteArray(size)
        buffer.position(buffer.position() + Int.SIZE_BYTES)
        getBytes(bytes)
        return bytes
    }

    override fun getString(): String = getByteArray().toString(Charsets.UTF_8)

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
        if (size < 0) throw InvalidRecordLengthException("Negative byte count: $size")
        if (size > buffer.remaining()) throw BufferUnderflowException()
        ByteArray(size).also { getBytes(it) }
    }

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
