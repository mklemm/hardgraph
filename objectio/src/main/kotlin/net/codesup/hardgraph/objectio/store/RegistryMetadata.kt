package net.codesup.hardgraph.objectio.store

import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.meta.StoredClassLayout
import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.ClassRegistryBuilder
import net.codesup.hardgraph.objectio.meta.MetadataTracker
import net.codesup.hardgraph.objectio.meta.StoredClassRegistry
import java.util.UUID

val fixedClassRegistryMetaId = UUID.nameUUIDFromBytes("hardgraph.registry-metadata.v1".encodeToByteArray())!!


/** The registry record must be readable before application codecs or layout IDs are known. */
internal class RegistryMetadata(val byteStore: ByteStore) {
    fun load(): StoredClassRegistry =
        byteStore.session(StorePartition.Meta).use { session ->
            val context = context(session)
            context.withLoadTracker {
                StoredClassRegistry(context.findAll(StoredClassLayout::class).map { it.second })
            }
        }

    companion object {
        private val bootstrapRegistry = ClassRegistry.build(ClassRegistryBuilder::metaConfig)
        private val bootstrapCodecs = bootstrapRegistry.createCodecs()

        fun context(session: ByteStoreSession): CodecContext =
            CodecContext(bootstrapRegistry, MetadataTracker.empty(), bootstrapCodecs, session, StorePartition.Meta)
    }
}
