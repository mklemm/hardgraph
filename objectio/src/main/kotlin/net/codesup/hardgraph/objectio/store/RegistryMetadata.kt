package net.codesup.hardgraph.objectio.store

import net.codesup.hardgraph.objectio.codecs.CodecRegistryBuilder
import net.codesup.hardgraph.objectio.meta.ClassLayoutVersion
import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.ClassRegistryBuilder
import net.codesup.hardgraph.objectio.meta.MetadataTracker
import net.codesup.hardgraph.objectio.meta.StoredClassLayout
import net.codesup.hardgraph.objectio.meta.StoredPropertyLayout
import net.codesup.hardgraph.objectio.meta.StoredClassRegistry
import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.codecs.SimpleCodecAdapterFactory
import net.codesup.hardgraph.objectio.codecs.SimpleCodecRegistry
import net.codesup.hardgraph.objectio.meta.TypeKind
import java.util.UUID

val fixedClassRegistryMetaId = UUID.nameUUIDFromBytes("hardgraph.registry-metadata.v1".encodeToByteArray())!!


/** The registry record must be readable before application codecs or layout IDs are known. */
internal class RegistryMetadata(val byteStore: ByteStore) {

    fun load(): StoredClassRegistry {
        return StoredClassRegistry(
            ClassRegistry.build(ClassRegistryBuilder::metaConfig).let { registry ->
                ObjectStore(
                    byteStore,
                    registry,
                    MetadataTracker.empty(),
                    CodecRegistryBuilder(registry, registry.createCodecs())
                ).session(StorePartition.Meta)
            }.use { loadSession ->
                loadSession.findAll<ClassLayoutVersion>(StoredType(fixedClassRegistryMetaId)).map { (id, value) -> value }
            }
        )

    }
}


internal val layoutVersionCodecFactory = SimpleCodecAdapterFactory(
    SimpleCodecRegistry.SimpleCodec(ClassLayoutVersion::class, { version ->
        val history = generateSequence(version) { it.previousVersion }.toList()
        putInt(history.size)
        for ((id, layout) in history.asReversed()) {
            putUuid(id)
            putString(layout.className)
            putInt(layout.propertyLayouts.size)
            for (property in layout.propertyLayouts) {
                putString(property.name)
                putTypeRef(property.type)
                nullable(property.elementType) { putTypeRef(it) }
                nullable(property.mapKeyType) { putTypeRef(it) }
            }
        }
    }, {
        var version: ClassLayoutVersion? = null
        val versions = getInt()
        require(versions > 0) { "Invalid layout version count: $versions" }
        repeat(versions) {
            val id = getUuid()
            val name = getString()
            val count = getInt()
            require(count >= 0) { "Invalid property count: $count" }
            val properties = buildList {
                repeat(count) {
                    add(StoredPropertyLayout(getString(), getTypeRef(), nullable { getTypeRef() }, nullable { getTypeRef() }))
                }
            }
            version = ClassLayoutVersion(id, StoredClassLayout(name, properties), version)
        }
        checkNotNull(version)
    })
)

private fun DataSink.putTypeRef(ref: StoredTypeRef) {
    putUuid(ref.typeId)
    putBoolean(ref.isNullable)
    putString(ref.kind.name)
}

private fun DataSource.getTypeRef() = StoredTypeRef(getUuid(), getBoolean(), TypeKind.valueOf(getString()))
