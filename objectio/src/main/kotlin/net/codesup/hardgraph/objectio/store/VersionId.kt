/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.store

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import java.util.UUID

/** An exact revision of an object history. Revisions start at zero. */
data class VersionId(val objectId: UUID, val id: UInt = 0u) {
    fun next(): VersionId {
        check(id < UInt.MAX_VALUE) { "Version number exhausted for $objectId" }
        return copy(id = id + 1u)
    }
}

fun DataSink.putVersionId(value: VersionId): DataSink = putUuid(value.objectId).putUInt(value.id)

fun DataSource.getVersionId(): VersionId = VersionId(getUuid(), getUInt())
