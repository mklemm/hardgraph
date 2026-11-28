/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta.persistent

import java.util.UUID
import net.codesup.hardgraph.core.meta.ClassKind
import net.codesup.hardgraph.core.meta.TypeBound
import net.codesup.hardgraph.core.meta.TypeRefTarget
import net.codesup.hardgraph.core.store.VersionId

/**
 * An immutable snapshot of the committed layout descriptors. Contains no domain-class bindings.
 *
 * @param classLayouts Layout revisions to snapshot together with their predecessor chains.
 */
class StoredClassRegistry(classLayouts: List<StoredClassLayout>) {
    private val byId = buildMap<VersionId, StoredClassLayout> {
        fun snapshot(layout: StoredClassLayout): StoredClassLayout = get(layout.id) ?: run {
            val fields = layout.layout.propertyLayouts.map { it.copy(type = it.type.snapshot(), declaredType = it.declaredType.snapshot()) }
            layout.copy(
                layout = layout.layout.copy(propertyLayouts = java.util.List.copyOf(fields), payloadEncoding = layout.layout.payloadEncoding.snapshot(),
                    supertypes = java.util.List.copyOf(layout.layout.supertypes.map(TypeBound::snapshot)),
                    propertyOrder = java.util.List.copyOf(layout.layout.propertyOrder),
                    typeParameters = java.util.List.copyOf(layout.layout.typeParameters.map {
                        it.copy(upperBounds = java.util.List.copyOf(it.upperBounds.map(TypeBound::snapshot)))
                    })),
                previousVersion = layout.previousVersion?.let(::snapshot),
            ).also { put(it.id, it) }
        }
        classLayouts.forEach(::snapshot)
    }
    /** All exact layout revisions in the snapshot, including reachable predecessors. */
    val classLayouts: List<StoredClassLayout> = java.util.List.copyOf(byId.values)
    private val histories = this.classLayouts.groupBy { it.id.objectId }.mapValues { (_, versions) ->
        java.util.List.copyOf(versions.sortedBy { it.id })
    }
    private val heads = histories.values.map { it.last() }.groupBy { it.layout.className }.mapValues { (name, heads) ->
        check(heads.size == 1) { "Conflicting layout histories for $name" }
        heads.single()
    }

    /** Returns the schema revision identified by [id], or null if it is absent from this snapshot. */
    fun layout(id: VersionId): StoredClassLayout? = byId[id]

    private val wireLayouts = java.util.concurrent.ConcurrentHashMap<VersionId, StoredWireLayout>()

    /** Complete ordered property sequence, including inherited and transient declarations at their logical indices. */
    fun orderedProperties(schemaId: VersionId): List<StoredPropertyLayout> =
        byId.getValue(schemaId).layout.orderedFields(schemaId) { byId.getValue(it).layout }.map { it.field }

    /** Resolve a schema revision to the physical format shared with its wire-compatible predecessors. */
    fun wireLayout(schemaId: VersionId): StoredWireLayout {
        return wireLayouts.computeIfAbsent(byId.getValue(schemaId).wireLayoutId) { anchor ->
            byId.getValue(anchor).layout.wireLayout(anchor, { byId.getValue(it).layout }, { byId[it]?.wireLayoutId ?: it })
        }
    }

    /** The exact direct superclass edge, including its type arguments. Interfaces have no superclass. */
    fun superclassOf(layout: StoredClassLayout): TypeBound? =
        if (layout.layout.classKind.isInterface) null else layout.layout.supertypes.singleOrNull { !parentKind(it).isInterface }

    /** Directly implemented or extended interfaces, in stored declaration order. */
    fun interfacesOf(layout: StoredClassLayout): List<TypeBound> =
        layout.layout.supertypes.filter { parentKind(it).isInterface }

    private fun parentKind(edge: TypeBound): ClassKind {
        val id = (edge.target as TypeRefTarget.Layout).id
        return requireNotNull(byId[id]) { "Missing supertype layout $id" }.layout.classKind
    }

    /** All revisions in ascending version order. */
    fun history(objectId: UUID): List<StoredClassLayout> = histories[objectId].orEmpty()

    /** Returns the head revision for the stored [className], or null if the name is unknown. */
    fun latest(className: String): StoredClassLayout? = heads[className]

    internal fun currentLayouts(): Map<String, StoredClassLayout> = heads
}

/**
 * Names the stored registry snapshot used for schema inspection and runtime binding after
 * reopening a store.
 */
typealias StoredSchema = StoredClassRegistry

private fun StoredTypeRef.snapshot(): StoredTypeRef =
    copy(arguments = java.util.List.copyOf(arguments.map { it.snapshot() }))

private fun PayloadEncoding.snapshot(): PayloadEncoding = when (this) {
    is PayloadEncoding.DescribedCodec -> copy(root = root.mapSlots { it.snapshot() })
    is PayloadEncoding.Content -> copy(root = root.mapSlots { it.snapshot() })
    is PayloadEncoding.EnumByName -> copy(symbols = java.util.List.copyOf(symbols))
    is PayloadEncoding.Codec, PayloadEncoding.OrderedProperties -> this
}

private fun TypeBound.snapshot(): TypeBound = copy(arguments = java.util.List.copyOf(arguments.map { it.snapshot() }))
