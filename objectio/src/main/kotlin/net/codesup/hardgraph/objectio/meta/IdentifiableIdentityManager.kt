/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.IdentityManager

/** Obtains the stored revision ID from the instance’s [Identifiable.id] property. */
class IdentifiableIdentityManager<T : Any>: IdentityManager<T> {
    override val providerId: ProviderId? get() = null
    override fun obtainId(any: T): VersionId {
        return (any as Identifiable).id
    }

    override fun assignId(any: T, id: VersionId) {
       // Do nothing, objects get their Identity right from the start
    }
}
