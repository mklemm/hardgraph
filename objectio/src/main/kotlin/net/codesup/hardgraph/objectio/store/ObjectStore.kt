package net.codesup.hardgraph.objectio.store

import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.codecs.CodecRegistryBuilder
import net.codesup.hardgraph.objectio.meta.MetadataTracker
import net.codesup.hardgraph.objectio.meta.ClassRegistry

class ObjectStore internal constructor(
    val byteStore: ByteStore,
    val classRegistry: ClassRegistry,
    val metadataTracker: MetadataTracker,
    val runtimeCodecRegistryBuilder: CodecRegistryBuilder
) {
    fun session(partition: StorePartition = StorePartition.Objects): ServerSession {
        val storeSession = byteStore.session()
        val codecContext = CodecContext(
            classRegistry,
            metadataTracker,
            runtimeCodecRegistryBuilder,
            storeSession,
            partition,
        )
        return ServerSession(this, codecContext, storeSession)
    }
}


