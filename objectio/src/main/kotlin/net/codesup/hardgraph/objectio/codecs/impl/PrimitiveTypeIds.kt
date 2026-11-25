package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.codecs.CodecArgument
import net.codesup.hardgraph.objectio.codecs.ValueCodec
import net.codesup.hardgraph.objectio.store.getVersionId
import net.codesup.hardgraph.objectio.store.putVersionId
import java.util.UUID
import kotlin.reflect.KClass

class PrimitiveCodec<T : Any> internal constructor(
    val typeId: VersionId,
    val type: KClass<T>,
    val writer: DataSink.(T) -> DataSink,
    val nullableWriter: DataSink.(T?) -> DataSink,
    val reader: DataSource.() -> T,
    val nullableReader: DataSource.() -> T?,
) : ValueCodec<T> {
    override val valueClass: KClass<T> get() = type
    override fun encode(context: CodecContext, value: T, sink: DataSink, arguments: List<CodecArgument<*>>) {
        sink.writer(value)
    }
    override fun decode(context: CodecContext, id: VersionId, source: DataSource, arguments: List<CodecArgument<*>>): T =
        source.reader()
}

/** Stable UUIDs and codecs for the built-in scalar types. */
object PrimitiveCodecs {
    private val codecsById = listOf(
        PrimitiveCodec(
            VersionId(UUID.fromString("63a3c427-9b72-44a3-a677-701720b00a94")), Boolean::class,
            DataSink::putBoolean, DataSink::putNullableBoolean,
            DataSource::getBoolean, DataSource::getNullableBoolean,
        ),
        PrimitiveCodec(
            VersionId(UUID.fromString("c4380600-9efa-42d1-a3bf-e6d8ed3bd53c")), Byte::class,
            DataSink::putByte, DataSink::putNullableByte,
            DataSource::getByte, DataSource::getNullableByte,
        ),
        PrimitiveCodec(
            VersionId(UUID.fromString("8c14ebea-a344-4601-9cf4-93a22720b0dc")), Short::class,
            DataSink::putShort, DataSink::putNullableShort,
            DataSource::getShort, DataSource::getNullableShort,
        ),
        PrimitiveCodec(
            VersionId(UUID.fromString("0dd1fccb-840c-4268-b557-4ce69716f234")), Int::class,
            DataSink::putInt, DataSink::putNullableInt,
            DataSource::getInt, DataSource::getNullableInt,
        ),
        PrimitiveCodec(
            VersionId(UUID.fromString("932f545e-6882-416f-a5b6-422a2f376cc7")), Long::class,
            DataSink::putLong, DataSink::putNullableLong,
            DataSource::getLong, DataSource::getNullableLong,
        ),
        PrimitiveCodec(
            VersionId(UUID.fromString("b3f4f749-9a6e-4ef2-ba02-ed035550ffec")), UByte::class,
            DataSink::putUByte, DataSink::putNullableUByte,
            DataSource::getUByte, DataSource::getNullableUByte,
        ),
        PrimitiveCodec(
            VersionId(UUID.fromString("4d55c34e-6360-45c2-a2ad-67f1e209c5df")), UShort::class,
            DataSink::putUShort, DataSink::putNullableUShort,
            DataSource::getUShort, DataSource::getNullableUShort,
        ),
        PrimitiveCodec(
            VersionId(UUID.fromString("1b6d7c92-ae8e-493a-a9d4-d3076b04530d")), UInt::class,
            DataSink::putUInt, DataSink::putNullableUInt,
            DataSource::getUInt, DataSource::getNullableUInt,
        ),
        PrimitiveCodec(
            VersionId(UUID.fromString("08f8c0ed-f877-4b7d-95c5-133eb373f0f3")), ULong::class,
            DataSink::putULong, DataSink::putNullableULong,
            DataSource::getULong, DataSource::getNullableULong,
        ),
        PrimitiveCodec(
            VersionId(UUID.fromString("c249a9e4-2b0e-4564-a26c-48c53f3fa236")), Float::class,
            DataSink::putFloat, DataSink::putNullableFloat,
            DataSource::getFloat, DataSource::getNullableFloat,
        ),
        PrimitiveCodec(
            VersionId(UUID.fromString("d7314a1f-aee2-445c-87aa-993790e2dd78")), Double::class,
            DataSink::putDouble, DataSink::putNullableDouble,
            DataSource::getDouble, DataSource::getNullableDouble,
        ),
        PrimitiveCodec(
            VersionId(UUID.fromString("816168e6-7161-44c0-9b64-8ad722c77f88")), Char::class,
            DataSink::putChar, DataSink::putNullableChar,
            DataSource::getChar, DataSource::getNullableChar,
        ),
        PrimitiveCodec(
            VersionId(UUID.fromString("632a5edd-2dbc-457a-a472-0110dece06d1")), String::class,
            DataSink::putString, DataSink::putNullableString,
            DataSource::getString, DataSource::getNullableString,
        ),
        PrimitiveCodec(
            VersionId(UUID.fromString("ffb9db31-24d0-4777-8629-204e7030be81")), UUID::class,
            DataSink::putUuid, DataSink::putNullableUuid,
            DataSource::getUuid, DataSource::getNullableUuid,
        ),
        PrimitiveCodec(
            VersionId(UUID.fromString("436c48e3-3d71-4a42-a6bb-5399a5c77533")), VersionId::class,
            DataSink::putVersionId, { nullable(it) { putVersionId(it) } },
            DataSource::getVersionId, { nullable { getVersionId() } },
        ),
    ).associateBy { it.typeId }

    private val idsByClass = codecsById.values.associate { it.type to it.typeId }

    fun idFor(kClass: KClass<out Any>): VersionId? = idsByClass[kClass]

    fun classFor(id: VersionId): KClass<out Any>? = codecsById[id]?.type

    fun <T : Any> codecFor(type: TypeRef<T>): PrimitiveCodec<T> {
        val codec = requireNotNull(codecsById[type.typeId]) { "Unknown primitive type ID ${type.typeId}" }
        @Suppress("UNCHECKED_CAST")
        return codec as PrimitiveCodec<T>
    }
}
