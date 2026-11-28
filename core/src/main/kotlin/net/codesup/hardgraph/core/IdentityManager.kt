/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core

import net.codesup.hardgraph.core.meta.LayoutComponent
import net.codesup.hardgraph.core.store.VersionId

/**
 * Associates live instances with stored revisions. Writers obtain IDs through this interface,
 * and readers assign the record ID to a restored instance.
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
