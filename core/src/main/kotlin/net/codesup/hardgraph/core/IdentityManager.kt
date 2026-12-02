/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core

import net.codesup.hardgraph.core.meta.LayoutComponent
import net.codesup.hardgraph.core.meta.RevisionIdentifiable
import net.codesup.hardgraph.core.store.VersionId

/**
 * Associates live instances with stored revisions. Writers obtain IDs through this interface,
 * and readers assign the record ID to a restored instance.
 *
 * Sessions using the same runtime layout share its manager. The standard manager reads
 * [RevisionIdentifiable.id] directly. For a plain object it tracks the instance with a weak key,
 * so passing that same instance to a later session preserves its revision ID. Each session
 * has its own read cache and can decode a separate instance for the same revision.
 *
 * Reopening the store with a fresh registry creates fresh standard managers. A plain object
 * retained from before reopening has no entry in the new table and receives a new history
 * on its first implicit write. Reading its stored revision instead calls [assignId] on the
 * newly decoded instance, so writing that instance again preserves the stored revision ID.
 *
 * @author Mirko Klemm 2026-11-20
 *
 */
interface IdentityManager<in T:Any> : LayoutComponent {
    /** Returns the revision ID to use when storing [any]. Repeated calls for the same instance must agree. */
    fun obtainId(any: T): VersionId
    /** Associates a decoded instance with [id] so subsequent writes can recover its stored identity. */
    fun assignId(any: T, id: VersionId)
}
