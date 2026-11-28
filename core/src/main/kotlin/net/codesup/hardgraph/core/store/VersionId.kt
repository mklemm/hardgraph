/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.store

import net.codesup.hardgraph.core.DataSink
import net.codesup.hardgraph.core.DataSource
import java.util.UUID
import kotlin.uuid.Uuid
import kotlin.uuid.toJavaUuid
import kotlin.time.Instant

/**
 * Immutable object-history key. Both UUIDs are encoded most-significant byte first.
 *
 * @property objectId Stable UUID shared by every revision of the same object or metadata history.
 * @property revisionId UUIDv7 identifying this exact revision within its history.
 */
@OptIn(kotlin.uuid.ExperimentalUuidApi::class)
data class VersionId(val objectId: UUID, val revisionId: UUID = Uuid.generateV7().toJavaUuid()) : Comparable<VersionId> {
    init {
        require(revisionId.version() == 7 && revisionId.variant() == 2) { "Expected an RFC UUIDv7 revision: $revisionId" }
    }

    /** Allocates a fresh revision later than this one, even if the predecessor's clock was ahead. */
    fun next(): VersionId {
        val next = VersionId(objectId)
        if (next > this) return next
        val millis = revisionId.mostSignificantBits ushr 16
        check(millis < 0xffff_ffff_ffffL) { "UUIDv7 timestamp exhausted" }
        return VersionId(objectId, Uuid.generateV7NonMonotonicAt(Instant.fromEpochMilliseconds(millis + 1)).toJavaUuid())
    }

    override fun compareTo(other: VersionId): Int {
        val historyOrder = compareUuid(objectId, other.objectId)
        return if (historyOrder != 0) historyOrder else compareUuid(revisionId, other.revisionId)
    }

    companion object {
        // Part of the bootstrap wire format. The remaining UUIDv7 bits identify the built-in type.
        private const val BOOTSTRAP_EPOCH_MILLIS = 1_795_651_200_000L

        /** Stable format identities for built-in types that must be known before reading the registry. */
        internal fun bootstrap(objectId: UUID): VersionId {
            val high = (BOOTSTRAP_EPOCH_MILLIS shl 16) or 0x7000 or (objectId.mostSignificantBits and 0xfff)
            val low = (objectId.leastSignificantBits and 0x3fff_ffff_ffff_ffffL) or Long.MIN_VALUE
            return VersionId(objectId, UUID(high, low))
        }
    }
}

private fun compareUuid(left: UUID, right: UUID): Int {
    val high = java.lang.Long.compareUnsigned(left.mostSignificantBits, right.mostSignificantBits)
    return if (high != 0) high else java.lang.Long.compareUnsigned(left.leastSignificantBits, right.leastSignificantBits)
}

/** Writes the history UUID followed by the revision UUID and returns this sink. */
fun DataSink.putVersionId(value: VersionId): DataSink = putUuid(value.objectId).putUuid(value.revisionId)

/** Reads the history and revision UUIDs in the order written by [putVersionId]. */
fun DataSource.getVersionId(): VersionId = VersionId(getUuid(), getUuid())
