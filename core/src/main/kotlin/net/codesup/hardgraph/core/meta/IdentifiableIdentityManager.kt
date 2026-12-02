/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta

import net.codesup.hardgraph.core.codecs.impl.ReferenceTableIdentityManager
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.IdentityManager

/** Uses [RevisionIdentifiable.id] when available and otherwise tracks the instance by weak JVM identity. */
class IdentifiableIdentityManager<T : Any>: IdentityManager<T> {
    private val fallback by lazy { ReferenceTableIdentityManager<T>() }

    override val providerId: ProviderId? get() = null
    override fun obtainId(any: T): VersionId {
        return (any as? RevisionIdentifiable)?.id ?: fallback.obtainId(any)
    }

    override fun assignId(any: T, id: VersionId) {
        if (any !is RevisionIdentifiable) fallback.assignId(any, id)
    }
}
