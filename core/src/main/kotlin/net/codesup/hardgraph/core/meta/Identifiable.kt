/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta

import net.codesup.hardgraph.core.store.VersionId
import kotlin.reflect.KClass

/**
 * Looks up [T] by its Kotlin qualified name using [Class.forName]. The name must be a JVM binary name.
 *
 * @author Mirko Klemm 2026-11-23
 *
 */
inline fun <reified T : Any> loadClass(): KClass<T> = loadClass(T::class.qualifiedName!!)

/** Loads the JVM class with binary name [qualifiedName] using [Class.forName] and returns its Kotlin class. */
fun <T : Any> loadClass(qualifiedName: String): KClass<T> = Class.forName(qualifiedName).kotlin as KClass<T>

/**
 * Exposes the exact revision ID carried by an instance for identity managers that read the ID
 * directly from the object.
 */
interface Identifiable {
    /** Exact object revision identity carried by this instance. */
    val id: VersionId
}

//data class ClassLayoutHistory(override val id: VersionId, val versions: List<ClassLayoutVersion>): Identifiable
