package net.codesup.hardgraph.objectio.store

import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.codecs.CodecRegistry
import net.codesup.hardgraph.objectio.meta.MetadataTracker
import net.codesup.hardgraph.objectio.meta.ClassRegistry

class ObjectStore internal constructor(
    val byteStore: ByteStore,
    val classRegistry: ClassRegistry,
    val metadataTracker: MetadataTracker,
    val codecRegistry: CodecRegistry
) {
    fun session(partition: StorePartition = StorePartition.Objects): ServerSession {
        val storeSession = byteStore.session(partition)
        val codecContext = if (partition == StorePartition.Meta) RegistryMetadata.context(storeSession) else CodecContext(
            classRegistry,
            metadataTracker,
            codecRegistry,
            storeSession,
            partition,
        )
        return ServerSession(this, codecContext, storeSession)
    }
}


