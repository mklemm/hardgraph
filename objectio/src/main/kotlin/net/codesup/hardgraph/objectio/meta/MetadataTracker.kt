package net.codesup.hardgraph.objectio.meta

import java.util.UUID

class MetadataTracker(storedData: StoredClassRegistry) {
    val storedTypes: MutableSet<UUID> =
        storedData.classLayouts.map { it.id }.toMutableSet()

    companion object {
        fun empty() = MetadataTracker(StoredClassRegistry(emptyList()))
    }
}
