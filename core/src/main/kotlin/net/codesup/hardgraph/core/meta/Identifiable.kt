/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta

import net.codesup.hardgraph.core.store.VersionId
import kotlin.reflect.KClass
import java.util.UUID

/**
 * Looks up [T] by its Kotlin qualified name using [Class.forName]. The name must be a JVM binary name.
 *
 * @author Mirko Klemm 2026-11-23
 *
 */
inline fun <reified T : Any> loadClass(): KClass<T> = loadClass(T::class.qualifiedName!!)

/** Loads the JVM class with binary name [qualifiedName] using [Class.forName] and returns its Kotlin class. */
fun <T : Any> loadClass(qualifiedName: String): KClass<T> = Class.forName(qualifiedName).kotlin as KClass<T>

/** Exposes the stable identity of an object across all revisions. */
interface Identifiable {
    val id: UUID
}

/** Exposes an exact revision for applications that manage versions explicitly. */
interface RevisionIdentifiable {
    val id: VersionId
}
