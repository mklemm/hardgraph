package net.codesup.hardgraph.objectio

import net.codesup.hardgraph.objectio.buffer.FinalReference
import net.codesup.hardgraph.objectio.buffer.OpenReference
import java.util.UUID

/**
 * @author Mirko Klemm 2026-11-20
 *
 */
interface DataSink {
    fun putBoolean(value: Boolean): DataSink
    fun putChar(value: Char): DataSink
    fun putLong(value: Long): DataSink
    fun putInt(value: Int): DataSink
    fun putShort(value: Short): DataSink
    fun putByte(b: Byte): DataSink
    fun putULong(value: ULong): DataSink
    fun putUInt(value: UInt): DataSink
    fun putUShort(value: UShort): DataSink
    fun putUByte(b: UByte): DataSink
    fun putFloat(value: Float): DataSink
    fun putDouble(value: Double): DataSink
    fun putBytes(b: ByteArray, pos: Int, size: Int): DataSink
    fun putString(value: String): DataSink
    fun putBytes(b: ByteArray) = putBytes(b, 0, b.size)
    fun putFinalReference(reference: FinalReference): DataSink
    fun putOpenReference(reference: OpenReference): DataSink
    fun putUuid(uuid: UUID): DataSink

    fun putNullableBoolean(value: Boolean?): DataSink
    fun putNullableChar(value: Char?): DataSink
    fun putNullableLong(value: Long?): DataSink
    fun putNullableInt(value: Int?): DataSink
    fun putNullableShort(value: Short?): DataSink
    fun putNullableByte(b: Byte?): DataSink
    fun putNullableULong(value: ULong?): DataSink
    fun putNullableUInt(value: UInt?): DataSink
    fun putNullableUShort(value: UShort?): DataSink
    fun putNullableUByte(b: UByte?): DataSink
    fun putNullableFloat(value: Float?): DataSink
    fun putNullableDouble(value: Double?): DataSink
    fun putNullableString(value: String?): DataSink
    fun putNullableBytes(b: ByteArray?): DataSink
    fun putNullableFinalReference(b: FinalReference?): DataSink
    fun putNullableOpenReference(openReference: OpenReference?): DataSink
    fun putNullableUuid(uuid: UUID?): DataSink

    fun <T:Any> nullable(value: T?, put:DataSink.(T) -> Unit): DataSink = value?.let {
        v -> putByte(1)
        put(value)
        return this
    } ?: putByte(0)
}
