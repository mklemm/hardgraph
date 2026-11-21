package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import java.util.UUID
import kotlin.reflect.KClass
import kotlin.reflect.full.cast

/** Stable UUIDs for the built-in scalar types. */
val primitiveTypeIds: Map<KClass<*>, UUID> = mapOf(
    Boolean::class to UUID.fromString("63a3c427-9b72-44a3-a677-701720b00a94"),
    Byte::class to UUID.fromString("c4380600-9efa-42d1-a3bf-e6d8ed3bd53c"),
    Short::class to UUID.fromString("8c14ebea-a344-4601-9cf4-93a22720b0dc"),
    Int::class to UUID.fromString("0dd1fccb-840c-4268-b557-4ce69716f234"),
    Long::class to UUID.fromString("932f545e-6882-416f-a5b6-422a2f376cc7"),
    UByte::class to UUID.fromString("b3f4f749-9a6e-4ef2-ba02-ed035550ffec"),
    UShort::class to UUID.fromString("4d55c34e-6360-45c2-a2ad-67f1e209c5df"),
    UInt::class to UUID.fromString("1b6d7c92-ae8e-493a-a9d4-d3076b04530d"),
    ULong::class to UUID.fromString("08f8c0ed-f877-4b7d-95c5-133eb373f0f3"),
    Float::class to UUID.fromString("c249a9e4-2b0e-4564-a26c-48c53f3fa236"),
    Double::class to UUID.fromString("d7314a1f-aee2-445c-87aa-993790e2dd78"),
    Char::class to UUID.fromString("816168e6-7161-44c0-9b64-8ad722c77f88"),
    String::class to UUID.fromString("632a5edd-2dbc-457a-a472-0110dece06d1"),
    UUID::class to UUID.fromString("ffb9db31-24d0-4777-8629-204e7030be81"),
)

val primitiveTypesById: Map<UUID, KClass<*>> =
    primitiveTypeIds.entries.associate { (type, id) -> id to type }

data class PrimitiveWriter<T : Any>(
    val type: KClass<T>,
    val writer: DataSink.(T) -> DataSink,
    val nullableWriter: DataSink.(T?) -> DataSink,
) {
    internal fun write(sink: DataSink, value: Any?, isNullable: Boolean) {
        if (isNullable) sink.nullableWriter(value?.let { type.cast(it) })
        else sink.writer(type.cast(value))
    }
}

data class PrimitiveReader<T : Any>(
    val type: KClass<T>,
    val reader: DataSource.() -> T,
    val nullableReader: DataSource.() -> T?,
)

private fun <T : Any> primitiveCodec(
    type: KClass<T>,
    writer: DataSink.(T) -> DataSink,
    nullableWriter: DataSink.(T?) -> DataSink,
    reader: DataSource.() -> T,
    nullableReader: DataSource.() -> T?,
) = PrimitiveWriter(type, writer, nullableWriter) to PrimitiveReader(type, reader, nullableReader)

private val primitiveCodecs = listOf(
    primitiveCodec(Boolean::class, DataSink::putBoolean, DataSink::putNullableBoolean, DataSource::getBoolean, DataSource::getNullableBoolean),
    primitiveCodec(Byte::class, DataSink::putByte, DataSink::putNullableByte, DataSource::getByte, DataSource::getNullableByte),
    primitiveCodec(Short::class, DataSink::putShort, DataSink::putNullableShort, DataSource::getShort, DataSource::getNullableShort),
    primitiveCodec(Int::class, DataSink::putInt, DataSink::putNullableInt, DataSource::getInt, DataSource::getNullableInt),
    primitiveCodec(Long::class, DataSink::putLong, DataSink::putNullableLong, DataSource::getLong, DataSource::getNullableLong),
    primitiveCodec(UByte::class, DataSink::putUByte, DataSink::putNullableUByte, DataSource::getUByte, DataSource::getNullableUByte),
    primitiveCodec(UShort::class, DataSink::putUShort, DataSink::putNullableUShort, DataSource::getUShort, DataSource::getNullableUShort),
    primitiveCodec(UInt::class, DataSink::putUInt, DataSink::putNullableUInt, DataSource::getUInt, DataSource::getNullableUInt),
    primitiveCodec(ULong::class, DataSink::putULong, DataSink::putNullableULong, DataSource::getULong, DataSource::getNullableULong),
    primitiveCodec(Float::class, DataSink::putFloat, DataSink::putNullableFloat, DataSource::getFloat, DataSource::getNullableFloat),
    primitiveCodec(Double::class, DataSink::putDouble, DataSink::putNullableDouble, DataSource::getDouble, DataSource::getNullableDouble),
    primitiveCodec(Char::class, DataSink::putChar, DataSink::putNullableChar, DataSource::getChar, DataSource::getNullableChar),
    primitiveCodec(String::class, DataSink::putString, DataSink::putNullableString, DataSource::getString, DataSource::getNullableString),
    primitiveCodec(UUID::class, DataSink::putUuid, DataSink::putNullableUuid, DataSource::getUuid, DataSource::getNullableUuid),
)

val primitiveWriters: Map<UUID, PrimitiveWriter<*>> =
    primitiveCodecs.associate { (writer, _) -> primitiveTypeIds.getValue(writer.type) to writer }

val primitiveReaders: Map<UUID, PrimitiveReader<*>> =
    primitiveCodecs.associate { (_, reader) -> primitiveTypeIds.getValue(reader.type) to reader }
