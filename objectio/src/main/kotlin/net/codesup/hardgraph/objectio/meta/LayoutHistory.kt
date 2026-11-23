package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.IdentityStrategy
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.store.StoredTypeRef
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

data class StoredClassRegistry(val classLayouts: List<ClassLayoutVersion>)

//data class ClassLayoutHistory(override val id: UUID, val versions: List<ClassLayoutVersion>): Identifiable

data class StoredClassLayout(val className: String, val propertyLayouts: List<StoredPropertyLayout>)

data class ClassLayoutVersion(override val id: UUID, val layout: StoredClassLayout): Identifiable {
    fun hasChanges(other: ClassLayoutVersion) = layout != other.layout
}

data class StoredPropertyLayout(val name: String, val type: StoredTypeRef, val elementType: StoredTypeRef?, val mapKeyType: StoredTypeRef?)

class IdentifiableIdentityStrategy: IdentityStrategy {
    override fun getId(any: Any): UUID {
        return (any as Identifiable).id
    }

    override fun setId(any: Any, id: UUID) {
       // Do nothing, objects get their Identity right from the start
    }
}

