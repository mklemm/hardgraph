/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs.impl

import net.codesup.hardgraph.core.meta.ProviderId
import net.codesup.hardgraph.core.meta.ClassLayout
import net.codesup.hardgraph.core.codecs.ObjectBuilder
import net.codesup.hardgraph.core.codecs.ObjectBuilderFactory
import kotlin.reflect.KClass
import kotlin.reflect.KFunction
import kotlin.reflect.KProperty1
import kotlin.reflect.full.declaredMemberProperties
import kotlin.reflect.full.memberProperties
import kotlin.reflect.full.primaryConstructor

/**
 * Matches persistent fields to primary-constructor parameters and validates that the stored
 * fields can construct the target class.
 *
 * @param kClass Class whose primary constructor supplies the reconstruction contract.
 */
class ValueConstructorObjectBuilderFactory<T : Any>(private val kClass: KClass<T>) : ObjectBuilderFactory<T> {
    override val providerId: ProviderId? get() = null
    /** Primary constructor used to bind decoded fields. Access fails if the class has none. */
    val constructor: KFunction<T> by lazy {
        requireNotNull(kClass.primaryConstructor) {
            "Class ${kClass.qualifiedName} must have a primary constructor."
        }
    }

    override fun objectBuilder(classLayout: ClassLayout<T>): ObjectBuilder<T> {
        return ValueConstructorObjectBuilder(classLayout, constructor)
    }

    override fun validateReadBinding(classLayout: ClassLayout<T>, properties: List<KProperty1<T, *>>) {
        val fields = properties.map { it.name }
        val parameters = constructor.parameters
        require(fields.all { name -> parameters.any { it.name == name } } &&
            parameters.all { it.isOptional || it.name in fields }) {
            "Constructor of ${kClass.java.name} cannot bind fields $fields for layout ${classLayout.id}"
        }
    }

    override fun resolveProperties(): Set<KProperty1<T, *>> {
        val parameters = kClass.primaryConstructor?.parameters.orEmpty()
        return buildSet {
            if (parameters.isNotEmpty()) {
                val byName = kClass.memberProperties.associateBy { it.name }
                parameters.mapNotNullTo(this) { byName[it.name] }
            }
            if (kClass.isAbstract || kClass.java.isInterface) {
                kClass.declaredMemberProperties.filterTo(this) { it.isAbstract }
            }
        }
    }
}
