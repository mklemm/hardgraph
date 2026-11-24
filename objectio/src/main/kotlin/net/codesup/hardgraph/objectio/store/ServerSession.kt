package net.codesup.hardgraph.objectio.store

import kotlinx.serialization.SerializationException
import net.codesup.hardgraph.objectio.Session
import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.meta.ClassLayout
import java.util.*
import kotlin.reflect.KClass
import kotlin.reflect.full.cast

class ServerSession internal constructor(
    val service: ObjectStore,
    val codecContext: CodecContext,
    val storeSession: ByteStoreSession
) :
    Session {
    override fun commit() {
        storeSession.commit()
    }

    override fun rollback() {
        storeSession.rollback()
    }

    override fun <T : Any> find(id: UUID, kClass: KClass<T>): T? {
        return try { codecContext.load(id, kClass) } catch (_: NoSuchElementException) { null }
    }

    override fun <T : Any> get(id: UUID, kClass: KClass<T>): T {
        return codecContext.load(id, kClass)
    }

    override fun <T : Any> query(predicate: (StoredType, UUID, T) -> Boolean): List<Pair<UUID, T>> {
        return codecContext.query(predicate)
    }

    override fun <T : Any> findAll(type: StoredType): List<Pair<UUID, T>> {
        return codecContext.findAll(type)
    }

    override fun <T : Any> put(value: T): UUID {
        return codecContext.store(value)
    }

    override fun delete(id: UUID) {
        storeSession.delete(id, codecContext.partition)
    }

    override fun <T : Any> delete(value: T) {
        delete(obtainId(service.classRegistry.layoutFor(value::class), value))
    }

    private fun <T : Any> obtainId(layout: ClassLayout<T>, value: Any): UUID =
        layout.identityManager.obtainId(layout.kClass.cast(value))

    override fun close() {
        storeSession.close()
    }

}
