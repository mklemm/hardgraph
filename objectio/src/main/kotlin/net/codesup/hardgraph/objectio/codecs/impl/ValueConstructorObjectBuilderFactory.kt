/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.meta.ProviderId
import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import net.codesup.hardgraph.objectio.codecs.ObjectBuilderFactory
import net.codesup.hardgraph.objectio.codecs.CodecContext
import kotlin.reflect.KClass
import kotlin.reflect.KFunction
import kotlin.reflect.KProperty1
import kotlin.reflect.full.memberProperties
import kotlin.reflect.full.primaryConstructor

/**
 * Matches persistent fields to primary-constructor parameters and validates that the stored
 * fields can construct the target class.
 */
class ValueConstructorObjectBuilderFactory<T : Any>(private val kClass: KClass<T>) : ObjectBuilderFactory<T> {
    override val providerId: ProviderId? get() = null
    val constructor: KFunction<T> by lazy {
        requireNotNull(kClass.primaryConstructor) {
            "Class ${kClass.qualifiedName} must have a primary constructor."
        }
    }

    override fun objectBuilder(classLayout: ClassLayout<T>, codecContext: CodecContext, id: VersionId): ObjectBuilder<T> {
        return ValueConstructorObjectBuilder(classLayout, id, constructor)
    }

    override fun validateReadBinding(classLayout: ClassLayout<T>, properties: List<KProperty1<T, *>>) =
        validateConstructorFields(classLayout.id, properties.map { it.name })

    internal fun validateConstructorFields(id: VersionId, fields: List<String>) {
        val parameters = constructor.parameters
        require(fields.all { name -> parameters.any { it.name == name } } &&
            parameters.all { it.isOptional || it.name in fields }) {
            "Constructor of ${kClass.java.name} cannot bind fields $fields for layout $id"
        }
    }

    override fun resolveProperties(): Set<KProperty1<T, *>> {
        val parameters = kClass.primaryConstructor?.parameters ?: return emptySet()
        val propertiesByName = kClass.memberProperties.associateBy { it.name }
        return parameters.mapNotNull { parameter -> propertiesByName[parameter.name] }.toSet()
    }

}
