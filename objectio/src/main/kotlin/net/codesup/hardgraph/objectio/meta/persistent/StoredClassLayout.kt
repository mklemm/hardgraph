package net.codesup.hardgraph.objectio.meta.persistent

import net.codesup.hardgraph.objectio.meta.Identifiable
import net.codesup.hardgraph.objectio.store.VersionId

/**
 * The layout version is both the metadata record key and a constructor field.
 */
data class StoredClassLayout(override val id: VersionId, val layout: StoredClassLayoutStructure, val previousVersion: StoredClassLayout?): Identifiable {
    init {
        require(previousVersion == null || previousVersion.id.next() == id) {
            "Layout version $id must directly follow its predecessor"
        }
    }

    fun hasChanges(other: StoredClassLayout) = layout != other.layout
}
