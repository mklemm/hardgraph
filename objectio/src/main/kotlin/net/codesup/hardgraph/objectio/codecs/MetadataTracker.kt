package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ClassLayoutVersion
import net.codesup.hardgraph.objectio.meta.StoredClassLayout
import net.codesup.hardgraph.objectio.meta.StoredClassRegistry
import java.util.UUID

class MetadataTracker(storedData: StoredClassRegistry) {
    val storedTypes: MutableMap<UUID, ClassLayoutVersion> =
        storedData.classLayouts.associateBy { it.id }.toMutableMap()

    fun recordClass(classLayout: ClassLayout<*>) {
        storedTypes.computeIfAbsent(classLayout.id) { previousId ->
            classLayout.toStoredVersion()
        }
    }

    fun getUpdated(): StoredClassRegistry = StoredClassRegistry(
        storedTypes.map { (id, v) -> ClassLayoutVersion(id, v.layout) }
    )

    companion object {
        fun empty() = MetadataTracker(StoredClassRegistry(emptyList()))
    }
}
