package net.codesup.hardgraph.objectio.store

import net.codesup.hardgraph.objectio.codecs.CodecRegistryBuilder
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ClassLayoutVersion
import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.ClassRegistryBuilder
import net.codesup.hardgraph.objectio.meta.MetadataTracker
import net.codesup.hardgraph.objectio.meta.StoredClassRegistry
import java.util.*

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
