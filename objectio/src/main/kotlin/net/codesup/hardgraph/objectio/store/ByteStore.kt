package net.codesup.hardgraph.objectio.store

interface ByteStore: ByteStoreSession {
    fun session(partition:StorePartition = StorePartition.Objects): ByteStoreSession
}
