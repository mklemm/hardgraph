/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.jta

import net.codesup.hardgraph.core.ScopedSession
import net.codesup.hardgraph.core.SessionAccess
import net.codesup.hardgraph.core.store.VersionId
import java.util.UUID
import kotlin.reflect.KClass

/** Provides data access within an active JTA transaction. The coordinator owns transaction completion. */
interface JtaSession : ScopedSession {
    // Preserve the public named argument used by existing JTA callers.
    @Suppress("PARAMETER_NAME_CHANGED_ON_OVERRIDE")
    override fun <T : Any> get(id: VersionId, type: KClass<T>): T
    @Suppress("PARAMETER_NAME_CHANGED_ON_OVERRIDE")
    override fun <T : Any> getLatest(objectId: UUID, type: KClass<T>): T

    /**
     * Runs [block] in the caller's active transaction. Successful changes commit when the coordinator
     * commits that transaction. An exception escaping the block marks the transaction rollback-only.
     */
    override operator fun <T> invoke(block: SessionAccess.() -> T): T
}
