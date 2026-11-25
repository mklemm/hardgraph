package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.IdentityManagerFactory
import net.codesup.hardgraph.objectio.IdentityManager
import java.util.*
import kotlin.reflect.KClass

/**
 * @author Mirko Klemm 2026-11-23
 *
 */
inline fun <reified T : Any> loadClass(): KClass<T> = loadClass(T::class.qualifiedName!!)

fun <T : Any> loadClass(qualifiedName: String): KClass<T> = Class.forName(qualifiedName).kotlin as KClass<T>

interface Identifiable {
    val id: VersionId
}

//data class ClassLayoutHistory(override val id: VersionId, val versions: List<ClassLayoutVersion>): Identifiable

class IdentifiableIdentityManager<T : Any>: IdentityManager<T> {
    override val providerId: ProviderId? get() = null
    override fun obtainId(any: T): VersionId {
        return (any as Identifiable).id
    }

    override fun assignId(any: T, id: VersionId) {
       // Do nothing, objects get their Identity right from the start
    }
}

class IdentifiableIdentityManagerFactory(): IdentityManagerFactory {
    override val providerId: ProviderId? get() = null
    override fun <T : Any> identityManager(): IdentityManager<T> {
        return IdentifiableIdentityManager()
    }

}
