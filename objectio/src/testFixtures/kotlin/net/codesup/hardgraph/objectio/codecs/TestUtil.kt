package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.ClassRegistryBuilder
import net.codesup.hardgraph.objectio.meta.MetadataTracker
import net.codesup.hardgraph.objectio.store.ObjectStore
import net.codesup.hardgraph.objectio.store.ByteStore
import net.codesup.hardgraph.objectio.store.ServerSession
import net.codesup.hardgraph.objectio.store.defaultConfig

data class TestSession(
    val session: ServerSession,
    val classRegistry: ClassRegistry,
    val codecRegistry: CodecRegistry,
    val context: CodecContext,
) : AutoCloseable by session {
    val recordCount: Int get() = (session.storeSession as MemoryStore.MemorySession).size
}

fun testClasses(
    store: ByteStore = MemoryStore(),
    block: ClassRegistryBuilder.() -> Unit = {},
): TestSession = testClasses(store, ClassRegistryBuilder().defaultConfig(block).build())

fun testClasses(store: ByteStore, registry: ClassRegistry): TestSession {
    val codecs = registry.createCodecs()
    val builder = CodecRegistryBuilder(registry, codecs)
    registry.classes.filterNot { it.isSequence }.forEach { builder.getOrCreateCodec(it) }
    val server = ObjectStore(store, registry, MetadataTracker.empty(), builder)
    val session = server.session()
    return TestSession(session, registry, codecs, session.codecContext)
}
