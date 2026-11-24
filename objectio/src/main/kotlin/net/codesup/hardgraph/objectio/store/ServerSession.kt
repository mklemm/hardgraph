package net.codesup.hardgraph.objectio.store

import net.codesup.hardgraph.objectio.Session
import net.codesup.hardgraph.objectio.codecs.CodecContext
import java.util.UUID
import kotlin.reflect.KClass

class ServerSession internal constructor (val service: ObjectStore, val codecContext: CodecContext, val storeSession: ByteStoreSession):
    Session {
    override fun commit() {
        synchronized(service.byteStore) {
            val metadata = service.metadataTracker.getUpdated(service.classRegistry)
            RegistryMetadata.mergeAndStore(storeSession, metadata)
            storeSession.commit()
        }
    }

    override fun rollback() {
        storeSession.rollback()
    }

    override fun <T : Any> find(id: UUID, kClass: KClass<T>): T? {
        return codecContext.load(id, kClass)
    }

    override fun <T : Any> get(id: UUID, kClass: KClass<T>): T {
        return codecContext.load(id, kClass)
    }

    override fun <T : Any> put(value: T): UUID {
        return codecContext.store(value)
    }

    override fun delete(id: UUID) {
        storeSession.delete(id)
    }

    override fun <T : Any> delete(value: T) {
        storeSession.delete(service.classRegistry.identityStrategy.getId(value))
    }

    override fun close() {
        storeSession.close()
    }

}
