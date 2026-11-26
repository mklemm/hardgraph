/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.meta.ProviderId
import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.IdentityManager
import java.util.*

/**
 * Tracks revision IDs by JVM reference identity so equal values in different instances can have
 * distinct histories.
 *
 * @author Mirko Klemm 2026-11-21
 *
 */
class ReferenceTableIdentityManager<T :Any>: IdentityManager<T> {
    override val providerId: ProviderId? get() = null
    private val references = IdentityHashMap<Any, VersionId>()

    override fun assignId(any: T, id: VersionId) {
        references[any] = id
    }

    @OptIn(ExperimentalStdlibApi::class)
    override fun obtainId(any: T): VersionId {
        return references.getOrPutIfMissing(any) {
            VersionId(UUID.randomUUID())
        }
    }
}
