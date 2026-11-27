/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.jta

import java.util.UUID
import net.codesup.hardgraph.objectio.store.IndexKey
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.store.VersionId
import kotlin.reflect.KClass

/** Object access within the owning JTA transaction. The coordinator owns session completion. */
interface JtaSession {
    fun lookupIndex(name: String, key: IndexKey): List<VersionId>
    fun <T : Any> put(value: T, topLevel: Boolean = true): VersionId
    /** Writes using the supplied class layout and concrete type arguments, optionally pinning the revision. */
    fun <T : Any> put(value: T, type: TypeRef<T>, topLevel: Boolean = true): VersionId
    fun <T : Any> get(id: VersionId, type: KClass<T>): T
    fun <T : Any> put(id: VersionId, value: T, topLevel: Boolean = true): VersionId
    fun <T : Any> getLatest(objectId: UUID, type: KClass<T>): T
    fun pin(id: VersionId): Boolean
    fun unpin(id: VersionId): Boolean
    fun isPinned(id: VersionId): Boolean
    fun delete(id: VersionId)
}
