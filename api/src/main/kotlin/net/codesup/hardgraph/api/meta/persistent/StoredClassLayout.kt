/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.api.meta.persistent

import net.codesup.hardgraph.api.meta.Identifiable
import net.codesup.hardgraph.api.store.VersionId

/**
 * The layout version is both the metadata record key and a constructor field.
 */
data class StoredClassLayout(
    override val id: VersionId,
    val layout: StoredClassLayoutStructure,
    val previousVersion: StoredClassLayout?,
    /** The schema revision that introduced the currently shared wire layout. */
    val wireLayoutId: VersionId = id,
) : Identifiable {
    init {
        require(wireLayoutId == id || wireLayoutId == previousVersion?.wireLayoutId) { "Unknown wire layout $wireLayoutId for schema $id" }
        require(previousVersion == null || (previousVersion.id.objectId == id.objectId && previousVersion.id < id)) {
            "Layout version $id must directly follow its predecessor"
        }
    }

    /** Returns whether the persisted layout structures differ, independently of the revision IDs. */
    fun hasChanges(other: StoredClassLayout) = layout != other.layout
}
