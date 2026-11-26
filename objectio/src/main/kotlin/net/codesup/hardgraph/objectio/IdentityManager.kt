/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio

import net.codesup.hardgraph.objectio.meta.LayoutComponent
import net.codesup.hardgraph.objectio.store.VersionId

/**
 * Associates live instances with stored revisions. Writers obtain IDs through this interface,
 * and readers assign the record ID to a restored instance.
 *
 * @author Mirko Klemm 2026-11-20
 *
 */
interface IdentityManager<in T:Any> : LayoutComponent {
    fun obtainId(any: T): VersionId
    fun assignId(any: T, id: VersionId)
}
