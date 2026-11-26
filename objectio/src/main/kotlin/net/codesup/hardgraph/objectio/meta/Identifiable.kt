package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.store.VersionId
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
