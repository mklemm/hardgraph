package net.codesup.hardgraph.objectio.store

import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.codecs.CodecRegistry
import net.codesup.hardgraph.objectio.codecs.CodecRegistryBuilder
import net.codesup.hardgraph.objectio.codecs.MetadataTracker
import net.codesup.hardgraph.objectio.meta.ClassRegistry

class ObjectStore internal constructor(
    val byteStore: ByteStore,
    val classRegistry: ClassRegistry,
    internal val codecRegistry: CodecRegistry,
    val metadataTracker: MetadataTracker,
    val runtimeCodecRegistryBuilder: CodecRegistryBuilder
) {
    fun session(): ServerSession {
        val storeSession = byteStore.session()
        val codecContext = CodecContext(
            classRegistry,
            metadataTracker,
            runtimeCodecRegistryBuilder,
            storeSession,
        )
        return ServerSession(this, codecContext, storeSession)
    }
}


