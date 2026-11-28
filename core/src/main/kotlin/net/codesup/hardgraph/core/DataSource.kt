/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core

import java.util.UUID

/**
 * Reads scalar values and byte sequences in payload order. Pair its operations with the
 * corresponding writes on [DataSink].
 *
 * @author Mirko Klemm 2026-11-20
 *
 */
interface DataSource {
    /** Reads a one-byte boolean. */
    fun getBoolean(): Boolean
    /** Reads a 16-bit UTF-16 code unit. */
    fun getChar(): Char
    /** Reads a signed 64-bit integer. */
    fun getLong(): Long
    /** Reads a signed 32-bit integer. */
    fun getInt(): Int
    /** Reads a signed 16-bit integer. */
    fun getShort(): Short
    /** Reads a signed 8-bit integer. */
    fun getByte(): Byte
    /** Reads an unsigned 64-bit integer. */
    fun getULong(): ULong
    /** Reads an unsigned 32-bit integer. */
    fun getUInt(): UInt
    /** Reads an unsigned 16-bit integer. */
    fun getUShort(): UShort
    /** Reads an unsigned 8-bit integer. */
    fun getUByte(): UByte
    /** Reads a 32-bit IEEE 754 value. */
    fun getFloat(): Float
    /** Reads a 64-bit IEEE 754 value. */
    fun getDouble(): Double
    /** Reads [size] raw bytes into [b] starting at [pos]. */
    fun getBytes(b: ByteArray, pos: Int, size: Int): DataSource
    /** Fills [b] with the next raw bytes and returns this source. */
    fun getBytes(b: ByteArray) = getBytes(b, 0, b.size)
    /** Reads a byte array prefixed by its 32-bit length. */
    fun getByteArray(): ByteArray {
        val size = getInt()
        val buf = ByteArray(size)
        getBytes(buf)
        return buf
    }
    /** Reads a UTF-8 string prefixed by its 32-bit byte count. */
    fun getString(): String
    /** Reads a UUID as two longs, most significant bits first. */
    fun getUuid(): UUID
    /** Reads a presence byte, returning null if absent or the result of [getBoolean] otherwise. */
    fun getNullableBoolean(): Boolean?
    /** Reads a presence byte, returning null if absent or the result of [getChar] otherwise. */
    fun getNullableChar(): Char?
    /** Reads a presence byte, returning null if absent or the result of [getLong] otherwise. */
    fun getNullableLong(): Long?
    /** Reads a presence byte, returning null if absent or the result of [getInt] otherwise. */
    fun getNullableInt(): Int?
    /** Reads a presence byte, returning null if absent or the result of [getShort] otherwise. */
    fun getNullableShort(): Short?
    /** Reads a presence byte, returning null if absent or the result of [getByte] otherwise. */
    fun getNullableByte(): Byte?
    /** Reads a presence byte, returning null if absent or the result of [getULong] otherwise. */
    fun getNullableULong(): ULong?
    /** Reads a presence byte, returning null if absent or the result of [getUInt] otherwise. */
    fun getNullableUInt(): UInt?
    /** Reads a presence byte, returning null if absent or the result of [getUShort] otherwise. */
    fun getNullableUShort(): UShort?
    /** Reads a presence byte, returning null if absent or the result of [getUByte] otherwise. */
    fun getNullableUByte(): UByte?
    /** Reads a presence byte, returning null if absent or the result of [getFloat] otherwise. */
    fun getNullableFloat(): Float?
    /** Reads a presence byte, returning null if absent or the result of [getDouble] otherwise. */
    fun getNullableDouble(): Double?
    /** Reads a presence byte, returning null if absent or the result of [getString] otherwise. */
    fun getNullableString(): String?
    /** Reads a presence byte followed by exactly [size] raw bytes when present. */
    fun getNullableBytes(size: Int): ByteArray?
    /**
     * Reads a presence byte and, when present, a length-prefixed byte array. The encoded length determines
     * the result size. The [size] argument is unused.
     */
    fun getNullableByteArray(size: Int): ByteArray? = nullable { getByteArray() }
    /** Reads a presence byte, returning null if absent or the result of [getUuid] otherwise. */
    fun getNullableUuid(): UUID?

    /** Reads a presence byte. Invokes [block] for a present value and returns null otherwise. */
    fun <T:Any> nullable(block:DataSource.() -> T): T? = if(getBoolean()) block() else null
}
