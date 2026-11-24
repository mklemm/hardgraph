package net.codesup.hardgraph.objectio.meta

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
    val id: UUID
}

//data class ClassLayoutHistory(override val id: UUID, val versions: List<ClassLayoutVersion>): Identifiable

class IdentifiableIdentityManager<T : Any>: IdentityManager<T> {
    override fun obtainId(any: T): UUID {
        return (any as Identifiable).id
    }

    override fun assignId(any: T, id: UUID) {
       // Do nothing, objects get their Identity right from the start
    }
}

class IdentifiableIdentityManagerFactory(): IdentityManagerFactory {
    override fun <T : Any> identityManager(): IdentityManager<T> {
        return IdentifiableIdentityManager()
    }

}
