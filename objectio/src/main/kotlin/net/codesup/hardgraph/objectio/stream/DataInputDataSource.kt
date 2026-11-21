package net.codesup.hardgraph.objectio.stream

import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.buffer.FinalReference
import net.codesup.hardgraph.objectio.buffer.OpenReference
import java.io.DataInput
import java.util.UUID

/**
 * Reads the same format as a big-endian ByteBuffer data source.
 *
 * @author Mirko Klemm 2026-11-20
 */
class DataInputDataSource(val dataInput: DataInput) : DataSource {
    override fun getBoolean(): Boolean = dataInput.readBoolean()
    override fun getChar(): Char = dataInput.readChar()
    override fun getLong(): Long = dataInput.readLong()
    override fun getInt(): Int = dataInput.readInt()
    override fun getShort(): Short = dataInput.readShort()
    override fun getByte(): Byte = dataInput.readByte()
    override fun getULong(): ULong = getLong().toULong()
    override fun getUInt(): UInt = getInt().toUInt()
    override fun getUShort(): UShort = dataInput.readUnsignedShort().toUShort()
    override fun getUByte(): UByte = dataInput.readUnsignedByte().toUByte()
    override fun getFloat(): Float = dataInput.readFloat()
    override fun getDouble(): Double = dataInput.readDouble()

    override fun getBytes(b: ByteArray, pos: Int, size: Int) = apply {
        dataInput.readFully(b, pos, size)
    }

    override fun getString(): String = String(readBytes(getInt()), Charsets.UTF_8)
    override fun getOpenReference(): OpenReference = OpenReference(getUuid(), getUuid())
    override fun getFinalReference(): FinalReference = FinalReference(getUuid())
    override fun getUuid(): UUID = UUID(getLong(), getLong())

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
    override fun getNullableBytes(size: Int): ByteArray? = getNullable { readBytes(size) }
    override fun getNullableFinalReference(): FinalReference? = getNullable { getFinalReference() }
    override fun getNullableOpenReference(): OpenReference? = getNullable { getOpenReference() }
    override fun getNullableUuid(): UUID? = getNullable { getUuid() }

    private fun readBytes(size: Int): ByteArray {
        require(size >= 0) { "Negative byte count: $size" }
        return ByteArray(size).also { getBytes(it) }
    }

    private inline fun <T : Any> getNullable(getValue: () -> T): T? =
        if (getBoolean()) getValue() else null
}
