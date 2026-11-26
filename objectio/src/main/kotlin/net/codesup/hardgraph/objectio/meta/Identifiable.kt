/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.store.VersionId
import kotlin.reflect.KClass

/**
 * @author Mirko Klemm 2026-11-23
 *
 */
inline fun <reified T : Any> loadClass(): KClass<T> = loadClass(T::class.qualifiedName!!)

fun <T : Any> loadClass(qualifiedName: String): KClass<T> = Class.forName(qualifiedName).kotlin as KClass<T>

/**
 * Exposes the exact revision ID carried by an instance for identity managers that read the ID
 * directly from the object.
 */
interface Identifiable {
    val id: VersionId
}

//data class ClassLayoutHistory(override val id: VersionId, val versions: List<ClassLayoutVersion>): Identifiable
