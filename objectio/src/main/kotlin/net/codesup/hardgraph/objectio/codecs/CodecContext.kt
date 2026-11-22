package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.store.ObjectStore
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.store.StoredTypeRef
import net.codesup.hardgraph.objectio.stream.StreamDataSink
import net.codesup.hardgraph.objectio.stream.StreamDataSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.*
import kotlin.reflect.KClass

class CodecContext internal constructor(
    val classRegistry: ClassRegistry,
    private val codecs: CodecRegistry,
    val store: ObjectStore,
) {

    private val referenceTracker = IdentityHashMap<Any, Pair<UUID, StoredType>>()
    private val codecBuilder = CodecContextBuilder(classRegistry, codecs)
    private var loadSession: LoadSession? = null

    private class LoadSession {
        val objects = mutableMapOf<UUID, Pair<StoredType, Any>>()
        val reading = mutableSetOf<UUID>()
    }

    fun store(value: Any): UUID =
        storeWithRuntimeCodec(value, getCodecByClass(value::class))

    private fun <T : Any> storeWithRuntimeCodec(value: Any, codec: Codec<T>): UUID =
        store(codec.checkedValue(value), codec)

    fun <T : Any> store(value: T, codec: Codec<T>): UUID {
        val type = codec.storedType()
        require(!codec.supportedClassLayout.isSequence || type.elementType != null) {
            "Storing a sequence requires an element type"
        }
        val objectId = classRegistry.identityStrategy.getId(value)
        val bytes = ByteArrayOutputStream()
        StreamDataSink(bytes).use { sink ->
            codec.encode(this, value, sink)
        }
        store.store(objectId, type, bytes.toByteArray())
        referenceTracker[value] = objectId to type
        return objectId
    }

    fun <T : Any> storeOrReference(value: T, codec: Codec<T>): UUID {
        val existing = referenceTracker[value] ?: return store(value, codec)
        require(existing.second == codec.storedType()) {
            "Object ${existing.first} is already stored with incompatible type metadata"
        }
        return existing.first
    }

    internal fun <T : Any> storeOrReferenceChecked(value: Any, codec: Codec<T>): UUID =
        storeOrReference(codec.checkedValue(value), codec)

    fun <T : Any> getCodecByClass(kClass: KClass<T>): Codec<T> =
        requireNotNull(codecs.find(classRegistry.layoutFor(kClass))) {
            "No codec registered for ${kClass.qualifiedName}"
        }

    internal fun <T : Any> getRuntimeCodec(typeId: UUID, declaredClass: KClass<T>): Codec<out T> =
        codecBuilder.getOrCreateCodec(classRegistry.runtimeLayoutFor(typeId, declaredClass))

    fun <T : Any> load(id: UUID, kClass: KClass<T>): T = loadStored(id) { type ->
        val layout = classRegistry.runtimeLayoutFor(type.typeId, kClass)
        if (type.elementType == null) {
            require(!layout.isSequence) { "Stored sequence $id has no element type metadata" }
            codecBuilder.getOrCreateCodec(layout)
        } else {
            val elementType = classRegistry.elementTypeFor(
                type.elementType.typeId,
                type.elementType.isNullable,
                type.elementType.kind
            )
            codecBuilder.createSequenceCodec(layout, elementType)
        }
    }

    fun <T : Any> load(id: UUID, codec: Codec<T>): T = loadStored(id) { codec }

    internal fun <T : Any> loadReference(id: UUID, declaredCodec: Codec<T>): T =
        loadStored(id) { declaredCodec.deriveRuntimeTypeCodec(this, it.typeId) }

    private fun <T : Any> loadStored(id: UUID, codecFor: (StoredType) -> Codec<out T>): T = withLoadSession {
        val session = checkNotNull(loadSession)
        val cached = session.objects[id]
        if (cached != null) {
            checkedCodec(id, cached.first, codecFor).checkedValue(cached.second)
        } else {
            check(session.reading.add(id)) { "Cannot construct cyclic reference to object $id" }
            try {
                val record = store.get(id)
                val codec = checkedCodec(id, record.type, codecFor)
                val value = StreamDataSource(ByteArrayInputStream(record.bytes)).use {
                    codec.decode(this, id, it)
                }
                session.objects[id] = record.type to value
                value
            } finally {
                session.reading.remove(id)
            }
        }
    }

    private fun <T : Any> checkedCodec(
        id: UUID,
        type: StoredType,
        codecFor: (StoredType) -> Codec<out T>,
    ): Codec<out T> = codecFor(type).also { codec ->
        val expected = codec.storedType()
        require(type == expected) { "Object $id has type metadata $type, expected $expected" }
    }

    private fun <T : Any> Codec<T>.storedType(): StoredType {
        val element = supportedElementLayout?.typeRef
        return StoredType(supportedClassLayout.id, element?.storedTypeRef())
    }

    private fun <T : Any> TypeRef<T>.storedTypeRef(): StoredTypeRef {
        return StoredTypeRef(typeId, isNullable, typeKind)
    }

    internal fun <T> withLoadSession(read: () -> T): T {
        if (loadSession != null) return read()
        loadSession = LoadSession()
        try {
            return read()
        } finally {
            loadSession = null
        }
    }

    inline fun <reified V : Any> DataSink.encode(v: V) = getCodecByClass(V::class).encode(this@CodecContext, v, this)
    inline fun <reified V : Any> DataSource.decode(id: UUID = inlineObjectId): V =
        getCodecByClass(V::class).decode(this@CodecContext, id, this)

    inline fun <reified V : Any> DataSink.encodeNullable(v: V?) = if (v == null) putBoolean(false) else {
        putBoolean(true);
        getCodecByClass(V::class).encode(this@CodecContext, v, this)
    }

    inline fun <reified V : Any> DataSource.decodeNullable(id: UUID = inlineObjectId): V? =
        if (getBoolean())
            getCodecByClass(V::class).decode(this@CodecContext, id, this)
        else null

    operator fun <T> invoke(block: CodecContext.() -> T):T = block()

    fun hasReference(value: Any): Boolean = referenceTracker.containsKey(value)

}
