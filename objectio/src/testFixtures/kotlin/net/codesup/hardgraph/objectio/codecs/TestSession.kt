package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.store.ServerSession

data class TestSession(
    val session: ServerSession,
    val classRegistry: ClassRegistry,
    val codecRegistry: CodecRegistry,
    val context: CodecContext,
) : AutoCloseable by session {
    val recordCount: Int get() = (session.storeSession as MemoryStore.MemorySession).size
}
