/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */
package net.codesup.hardgraph.web

import net.codesup.hardgraph.core.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.core.meta.TypeRefTarget
import net.codesup.hardgraph.core.store.VersionId
import java.net.URI
import java.util.UUID
import kotlin.reflect.full.memberProperties
import kotlin.reflect.full.primaryConstructor

/** Projects persisted declaration fields only. Computed accessors can require an already-bound type. */
internal fun schemaTree(value: Any?, exact: (VersionId) -> URI, latest: (UUID) -> URI): Any? {
    fun node(child: Any?) = schemaTree(child, exact, latest)
    return when (value) {
        null, is String, is Number, is UInt, is Boolean, is UUID -> value
        is Enum<*> -> value.name
        is VersionId -> PrimitiveCodecs.classFor(value)?.let { type ->
            mapOf("primitive" to type.qualifiedName, "objectId" to value.objectId, "revisionId" to value.revisionId)
        } ?: exact(value)
        is TypeRefTarget.History -> mapOf("kind" to "History", "target" to latest(value.objectId))
        is Iterable<*> -> value.map(::node)
        else -> {
            val type = value.javaClass.kotlin
            val fields = type.memberProperties.associateBy { it.name }
            buildMap {
                put("declaration", type.simpleName)
                for (parameter in type.primaryConstructor?.parameters.orEmpty()) {
                    val field = fields.getValue(requireNotNull(parameter.name))
                    put(field.name, node(field.get(value)))
                }
            }
        }
    }
}
