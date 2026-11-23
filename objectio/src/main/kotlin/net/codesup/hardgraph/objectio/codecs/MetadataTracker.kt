package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ClassLayoutVersion
import net.codesup.hardgraph.objectio.meta.StoredClassRegistry
import java.util.UUID

class MetadataTracker(storedData: StoredClassRegistry) {
    val storedTypes: MutableMap<UUID, ClassLayoutVersion> =
        storedData.classLayouts.associateBy { it.id }.toMutableMap()

    fun recordClass(classLayout: ClassLayout<*>) {
        storedTypes.computeIfAbsent(classLayout.id) {
            classLayout.toStoredVersion()
        }
    }

    fun getUpdated(): StoredClassRegistry = StoredClassRegistry(storedTypes.values.toList())

    fun getUpdated(classRegistry: ClassRegistry): StoredClassRegistry =
        StoredClassRegistry(classRegistry.classes.map { it.toStoredVersion() })

    companion object {
        fun empty() = MetadataTracker(StoredClassRegistry(emptyList()))
    }
}
