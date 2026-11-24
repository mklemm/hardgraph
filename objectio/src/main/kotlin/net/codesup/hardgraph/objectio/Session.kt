package net.codesup.hardgraph.objectio

import net.codesup.hardgraph.objectio.store.StorePartition
import net.codesup.hardgraph.objectio.store.StoredType
import java.util.UUID
import kotlin.reflect.KClass

/**
 * @author Mirko Klemm 2026-11-23
 *
 */
interface Session: AutoCloseable {
    fun commit()
    fun rollback()
    fun <T:Any> find(id: UUID, kClass: KClass<T>): T?
    fun <T:Any> get(id: UUID, kClass: KClass<T>): T
    fun <T: Any> query(predicate: (StoredType, UUID, T) -> Boolean): List<Pair<UUID,T>>
    fun <T: Any> findAll(type: StoredType): List<Pair<UUID,T>>
    fun <T:Any> put(value: T):UUID
    fun delete(id: UUID)
    fun <T:Any> delete(value: T)
}

inline fun <reified T:Any> Session.find(id: UUID): T? = find(id, T::class)
inline fun <reified T:Any> Session.get(id: UUID): T = get(id, T::class)
