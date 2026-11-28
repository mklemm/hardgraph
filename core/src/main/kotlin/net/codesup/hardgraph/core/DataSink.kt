/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core

import java.util.UUID

/**
 * Writes scalar values and byte sequences to a binary codec payload. Its nullable operations
 * write a presence marker before a present value.
 *
 * @author Mirko Klemm 2026-11-20
 *
 */
interface DataSink {
    /** Writes a one-byte boolean. */
    fun putBoolean(value: Boolean): DataSink
    /** Writes a 16-bit UTF-16 code unit. */
    fun putChar(value: Char): DataSink
    /** Writes a signed 64-bit integer. */
    fun putLong(value: Long): DataSink
    /** Writes a signed 32-bit integer. */
    fun putInt(value: Int): DataSink
    /** Writes a signed 16-bit integer. */
    fun putShort(value: Short): DataSink
    /** Writes a signed 8-bit integer. */
    fun putByte(b: Byte): DataSink
    /** Writes an unsigned 64-bit integer. */
    fun putULong(value: ULong): DataSink
    /** Writes an unsigned 32-bit integer. */
    fun putUInt(value: UInt): DataSink
    /** Writes an unsigned 16-bit integer. */
    fun putUShort(value: UShort): DataSink
    /** Writes an unsigned 8-bit integer. */
    fun putUByte(b: UByte): DataSink
    /** Writes a 32-bit IEEE 754 value. */
    fun putFloat(value: Float): DataSink
    /** Writes a 64-bit IEEE 754 value. */
    fun putDouble(value: Double): DataSink
    /** Writes [size] raw bytes from [b] starting at [pos]. */
    fun putBytes(b: ByteArray, pos: Int, size: Int): DataSink
    /** Writes a UTF-8 string prefixed by its 32-bit byte count. */
    fun putString(value: String): DataSink
    /** Writes all bytes of [b] without a length prefix. */
    fun putBytes(b: ByteArray) = putBytes(b, 0, b.size)
    /** Writes a byte array prefixed by its 32-bit length. */
    fun putByteArray(b: ByteArray): DataSink
    /** Writes a UUID as two longs, most significant bits first. */
    fun putUuid(uuid: UUID): DataSink

    /** Writes a presence byte followed by the [putBoolean] encoding when present. */
    fun putNullableBoolean(value: Boolean?): DataSink
    /** Writes a presence byte followed by the [putChar] encoding when present. */
    fun putNullableChar(value: Char?): DataSink
    /** Writes a presence byte followed by the [putLong] encoding when present. */
    fun putNullableLong(value: Long?): DataSink
    /** Writes a presence byte followed by the [putInt] encoding when present. */
    fun putNullableInt(value: Int?): DataSink
    /** Writes a presence byte followed by the [putShort] encoding when present. */
    fun putNullableShort(value: Short?): DataSink
    /** Writes a presence byte followed by the [putByte] encoding when present. */
    fun putNullableByte(b: Byte?): DataSink
    /** Writes a presence byte followed by the [putULong] encoding when present. */
    fun putNullableULong(value: ULong?): DataSink
    /** Writes a presence byte followed by the [putUInt] encoding when present. */
    fun putNullableUInt(value: UInt?): DataSink
    /** Writes a presence byte followed by the [putUShort] encoding when present. */
    fun putNullableUShort(value: UShort?): DataSink
    /** Writes a presence byte followed by the [putUByte] encoding when present. */
    fun putNullableUByte(b: UByte?): DataSink
    /** Writes a presence byte followed by the [putFloat] encoding when present. */
    fun putNullableFloat(value: Float?): DataSink
    /** Writes a presence byte followed by the [putDouble] encoding when present. */
    fun putNullableDouble(value: Double?): DataSink
    /** Writes a presence byte followed by the [putString] encoding when present. */
    fun putNullableString(value: String?): DataSink
    /** Writes a presence byte followed by the raw bytes of [b] when present. */
    fun putNullableBytes(b: ByteArray?): DataSink
    /** Writes a presence byte followed by the [putByteArray] encoding when present. */
    fun putNullableByteArray(b: ByteArray?): DataSink = nullable(b) { putByteArray(it) }
    /** Writes a presence byte followed by the [putUuid] encoding when present. */
    fun putNullableUuid(uuid: UUID?): DataSink

    /** Writes a presence byte and invokes [put] only when [value] is present. Returns this sink. */
    fun <T:Any> nullable(value: T?, put:DataSink.(T) -> Unit): DataSink = value?.let {
        v -> putByte(1)
        put(value)
        return this
    } ?: putByte(0)

}
