package net.codesup.hardgraph.objectio.meta

data class StoredClassRegistry(val classLayouts: List<StoredClassLayout>) {
    internal fun currentLayouts(): Map<String, StoredClassLayout> =
        classLayouts.groupBy { it.layout.className }.mapValues { (name, versions) ->
            val supersededIds = versions.mapNotNull { it.previousVersion?.id }.toSet()
            val heads = versions.filterNot { it.id in supersededIds }
            check(heads.size == 1) { "Conflicting layout versions for $name" }
            heads.single()
        }
}
