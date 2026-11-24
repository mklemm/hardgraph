package net.codesup.hardgraph.objectio.meta

import java.util.UUID

class MetadataTracker(storedData: StoredClassRegistry) {
    val storedTypes: MutableSet<UUID> =
        storedData.classLayouts.map { it.id }.toMutableSet()

    fun recordClass(classLayout: ClassLayout<*>):Boolean =
        storedTypes.add(classLayout.updatedVersion?.id ?: classLayout.id)

    companion object {
        fun empty() = MetadataTracker(StoredClassRegistry(emptyList()))
    }
}
