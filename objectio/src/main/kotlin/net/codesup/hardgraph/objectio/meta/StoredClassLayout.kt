package net.codesup.hardgraph.objectio.meta

import java.util.UUID

/**
 * The layout UUID intentionally appears both as the metadata record key and in the payload,
 * where the default codec reads it as a constructor argument.
 */
data class StoredClassLayout(override val id: UUID, val layout: StoredClassLayoutStructure, val previousVersion: StoredClassLayout?): Identifiable {
    fun hasChanges(other: StoredClassLayout) = layout != other.layout
}
