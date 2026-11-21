package net.codesup.hardgraph.objectio.stream

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.buffer.FinalReference
import net.codesup.hardgraph.objectio.buffer.OpenReference
import java.io.DataOutput
import java.util.UUID

/**
 * Writes the same format as a big-endian ByteBuffer data sink.
 *
 * @author Mirko Klemm 2026-11-20
 */
class DataOutputDataSink(val dataOutput: DataOutput) : DataSink {
    override fun putBoolean(value: Boolean) = apply { dataOutput.writeBoolean(value) }
    override fun putChar(value: Char) = apply { dataOutput.writeChar(value.code) }
    override fun putLong(value: Long) = apply { dataOutput.writeLong(value) }
    override fun putInt(value: Int) = apply { dataOutput.writeInt(value) }
    override fun putShort(value: Short) = apply { dataOutput.writeShort(value.toInt()) }
    override fun putByte(b: Byte) = apply { dataOutput.writeByte(b.toInt()) }
    override fun putULong(value: ULong) = putLong(value.toLong())
    override fun putUInt(value: UInt) = putInt(value.toInt())
    override fun putUShort(value: UShort) = putShort(value.toShort())
    override fun putUByte(b: UByte) = putByte(b.toByte())

    // DataOutput.writeFloat and writeDouble canonicalize NaN payloads.
    override fun putFloat(value: Float) = putInt(value.toRawBits())
    override fun putDouble(value: Double) = putLong(value.toRawBits())

    override fun putBytes(b: ByteArray, pos: Int, size: Int) = apply {
        dataOutput.write(b, pos, size)
    }

    override fun putString(value: String) = apply {
        val bytes = value.toByteArray(Charsets.UTF_8)
        putInt(bytes.size)
        putBytes(bytes)
    }

    override fun putOpenReference(reference: OpenReference) = putUuid(reference.typeId).putUuid(reference.uuid)
    override fun putFinalReference(reference: FinalReference) = putUuid(reference.uuid)

    override fun putUuid(uuid: UUID) = putLong(uuid.mostSignificantBits).putLong(uuid.leastSignificantBits)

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
    override fun putNullableUuid(uuid: UUID?) = putNullable(uuid) { putUuid(it) }

    private inline fun <T : Any> putNullable(value: T?, putValue: (T) -> Unit) = apply {
        putBoolean(value != null)
        if (value != null) putValue(value)
    }
}
