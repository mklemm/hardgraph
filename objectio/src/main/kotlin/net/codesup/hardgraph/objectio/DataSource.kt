package net.codesup.hardgraph.objectio

import net.codesup.hardgraph.objectio.buffer.FinalReference
import net.codesup.hardgraph.objectio.buffer.OpenReference
import java.util.UUID

/**
 * @author Mirko Klemm 2026-11-20
 *
 */
interface DataSource {
    fun getBoolean(): Boolean
    fun getChar(): Char
    fun getLong(): Long
    fun getInt(): Int
    fun getShort(): Short
    fun getByte(): Byte
    fun getULong(): ULong
    fun getUInt(): UInt
    fun getUShort(): UShort
    fun getUByte(): UByte
    fun getFloat(): Float
    fun getDouble(): Double
    /** Reads [size] raw bytes into [b] starting at [pos]. */
    fun getBytes(b: ByteArray, pos: Int, size: Int): DataSource
    fun getBytes(b: ByteArray) = getBytes(b, 0, b.size)
    fun getString(): String
    fun getFinalReference(): FinalReference
    fun getOpenReference(): OpenReference
    fun getUuid(): UUID
    fun getNullableBoolean(): Boolean?
    fun getNullableChar(): Char?
    fun getNullableLong(): Long?
    fun getNullableInt(): Int?
    fun getNullableShort(): Short?
    fun getNullableByte(): Byte?
    fun getNullableULong(): ULong?
    fun getNullableUInt(): UInt?
    fun getNullableUShort(): UShort?
    fun getNullableUByte(): UByte?
    fun getNullableFloat(): Float?
    fun getNullableDouble(): Double?
    fun getNullableString(): String?
    /** Reads a presence byte followed by exactly [size] raw bytes when present. */
    fun getNullableBytes(size: Int): ByteArray?
    fun getNullableFinalReference(): FinalReference?
    fun getNullableOpenReference(): OpenReference?
    fun getNullableUuid(): UUID?
}
