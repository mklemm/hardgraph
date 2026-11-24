package net.codesup.hardgraph.objectio.meta

import java.util.UUID

data class ClassLayoutVersion(override val id: UUID, val layout: StoredClassLayout, val previousVersion: ClassLayoutVersion?): Identifiable {
    fun hasChanges(other: ClassLayoutVersion) = layout != other.layout
}
