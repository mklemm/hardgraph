/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta

import kotlin.reflect.KClass
import kotlin.reflect.KType
import kotlin.reflect.KTypeParameter
import kotlin.reflect.KVariance
import kotlin.reflect.full.createType
import kotlin.reflect.full.isSubtypeOf
import kotlin.reflect.typeOf

/**
 * A declaration owned by one specific layout revision. Bound parameter targets refer back to this list.
 *
 * @property name Name of the parameter in the declaring layout.
 * @property target Positional target used to reference this parameter from a type tree.
 * @property variance Declaration-site variance of this parameter.
 * @property upperBounds Declared upper bounds, including any nested type arguments and parameter references.
 */
data class TypeParameter(
    val name: String,
    val target: TypeRefTarget.Parameter,
    val variance: KVariance,
    val upperBounds: List<TypeBound>,
) {
    /** Zero-based position in the enclosing layout's parameter list. */
    val index: Int get() = target.index

    init { require(name.isNotBlank()) }
}

internal fun ClassRegistryBuilder.declaredParameters(owner: KClass<*>): List<TypeParameter> {
    val parameters = declarationParameters(owner)
    val targets = parameters.indices.map(TypeRefTarget::Parameter)
    return parameters.mapIndexed { index, parameter ->
        TypeParameter(parameter.name, targets[index], parameter.variance, parameter.upperBounds.map { declarationType(owner, it) })
    }
}

internal fun ClassRegistryBuilder.declarationType(owner: KClass<*>, type: KType, propertyType: TypeRef<*>? = null): TypeBound {
    fun node(type: KType, variance: KVariance, slot: TypeRef<*>?): TypeBound {
        val target = when (val classifier = type.classifier) {
            is KClass<*> -> createTypeRef(classifier, type.isMarkedNullable).let { ref ->
                if (propertyType == null) ref.target else ref.target.forProperty(slot?.typeKind ?: ref.typeKind)
            }
            is KTypeParameter -> declarationParameters(owner).indexOf(classifier).takeIf { it >= 0 }?.let(TypeRefTarget::Parameter)
                ?: error("Unresolved bound parameter ${classifier.name} on ${owner.java.name}")
            else -> error("Unsupported bound $type on ${owner.java.name}")
        }
        val arguments = type.arguments.mapIndexed { index, projection ->
            projection.type?.let { node(it, requireNotNull(projection.variance), slot?.arguments?.getOrNull(index)) }
                ?: TypeBound(TypeRefTarget.Star, true, null, emptyList())
        }
        return TypeBound(target, type.isMarkedNullable, variance, arguments, type.collectionClassifier(owner))
    }
    return node(type, KVariance.INVARIANT, propertyType)
}

// KClass maps both Kotlin interfaces to the same JVM class. KType subtyping retains the distinction.
private val mutableCollectionTypes = mapOf(
    Iterable::class to typeOf<MutableIterable<*>?>(),
    Iterator::class to typeOf<MutableIterator<*>?>(),
    Collection::class to typeOf<MutableCollection<*>?>(),
    List::class to typeOf<MutableList<*>?>(),
    ListIterator::class to typeOf<MutableListIterator<*>?>(),
    Set::class to typeOf<MutableSet<*>?>(),
    Map::class to typeOf<MutableMap<*, *>?>(),
    Map.Entry::class to typeOf<MutableMap.MutableEntry<*, *>?>(),
)

private fun KType.collectionClassifier(owner: KClass<*>): String? {
    val erased = classifier as? KClass<*> ?: return null
    val mutableType = mutableCollectionTypes[erased] ?: return null
    if (!owner.java.isAnnotationPresent(Metadata::class.java)) return null
    if (!isSubtypeOf(mutableType)) return erased.qualifiedName
    // A flexible platform collection can accept its read-only counterpart as well.
    if (erased.createType(arguments).isSubtypeOf(this)) return null
    return if (erased == Map.Entry::class) "kotlin.collections.MutableMap.MutableEntry"
        else "kotlin.collections.Mutable${erased.simpleName}"
}

// Local collection views can capture a generic parameter of their enclosing JVM class or method.
private fun declarationParameters(owner: KClass<*>): List<KTypeParameter> {
    val declared = owner.typeParameters
    if (owner.java.enclosingClass == null || java.lang.reflect.Modifier.isStatic(owner.java.modifiers)) return declared
    val parameters = declared.toMutableList()
    fun collect(type: KType) {
        val parameter = type.classifier as? KTypeParameter
        if (parameter != null && parameter !in parameters) parameters.add(parameter)
        type.arguments.forEach { it.type?.let(::collect) }
    }
    owner.supertypes.forEach(::collect)
    return parameters
}
