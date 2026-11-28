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
import kotlin.reflect.full.withNullability
import kotlin.reflect.typeOf
import net.codesup.hardgraph.core.meta.persistent.StoredTypeRef

/** Refines one wire type and its generic arguments, on a reflected property or a codec content slot. */
class TypeRefLayoutBuilder internal constructor() {
    internal var typeKind: TypeKind? = null
    private var nullability: Boolean? = null
    private var concreteType: KType? = null
    private var parameterIndex: Int? = null
    private val arguments = mutableMapOf<Int, TypeRefLayoutBuilder>()

    /** Sets the kind here, or on the generic argument selected by the zero-based path. */
    fun kind(kind: TypeKind, vararg path: Int) {
        var edge = this
        for (index in path) edge = edge.child(index)
        edge.typeKind = kind
    }
    /** Stores the target value's payload inline at this position. */
    fun inlineValue() = kind(TypeKind.ValueType)
    /** Stores the exact target revision ID and retains that revision through this edge. */
    fun hardReference() = kind(TypeKind.ReferenceType)
    /** Stores the target history ID and reads its latest visible revision. This edge does not retain the target. */
    fun softReference() = kind(TypeKind.SoftReferenceType)
    /** Overrides wire nullability at this position. A nullable property slot must be compatible with its declaration. */
    fun nullable(nullable: Boolean = true) { nullability = nullable }

    /** Selects a concrete wire type. A reflected property's declaration must accept this type. */
    fun target(type: KType) {
        require(type.classifier is KClass<*>) { "Expected a concrete target, got $type" }
        concreteType = type
        parameterIndex = null
    }
    /** Uses the concrete [type] as this slot's target. Use the KType overload for parameterized targets. */
    fun target(type: KClass<*>) = target(type.createType())
    /** Sets this slot's concrete target to [T], preserving its supplied generic arguments. */
    inline fun <reified T> target() = target(typeOf<T>())

    /** Binds the edge to a type parameter of the enclosing class, in declaration order. */
    fun parameter(index: Int) {
        require(index >= 0)
        parameterIndex = index
        concreteType = null
    }

    /** Applies [configure] to the type argument at zero-based [index] within this slot. */
    fun argument(index: Int, configure: TypeRefLayoutBuilder.() -> Unit) {
        child(index).configure()
    }

    private fun child(index: Int): TypeRefLayoutBuilder {
        require(index >= 0) { "Negative type argument index $index" }
        return arguments.getOrPut(index, ::TypeRefLayoutBuilder)
    }

    internal fun resolve(
        registry: ClassRegistryBuilder, owner: KClass<*>, base: StoredTypeRef, declared: KType? = null,
    ): StoredTypeRef {
        val concrete = concreteType
        val parameter = parameterIndex
        val ref = when {
            concrete != null -> {
                require(declared == null || concrete.withNullability(false).isSubtypeOf(declared.withNullability(true))) {
                    "Wire target $concrete is incompatible with declared type $declared on ${owner.java.name}"
                }
                registry.reflectedEdge(owner, concrete, null).copy(isNullable = base.isNullable)
            }
            parameter != null -> {
                require(parameter in owner.typeParameters.indices &&
                    (declared == null || declared.classifier == owner.typeParameters[parameter])) {
                    "Invalid parameter $parameter for ${owner.java.name} at $declared"
                }
                StoredTypeRef(TypeRefTarget.Parameter(parameter), base.isNullable, null)
            }
            else -> base
        }
        val kind = typeKind ?: ref.kind
        val nullable = nullability ?: ref.isNullable
        require(declared == null || !nullable || declared.isMarkedNullable || ref.target == TypeRefTarget.Star) {
            "Nullable wire type for non-null declaration $declared"
        }
        if (ref.target is TypeRefTarget.Layout || ref.target is TypeRefTarget.History) {
            require((ref.kind == TypeKind.Primitive) == (kind == TypeKind.Primitive)) {
                "Incompatible kind $kind for ${ref.target}"
            }
        }
        val target = if (ref.target is TypeRefTarget.History && kind == TypeKind.ValueType)
            TypeRefTarget.Layout(registry.currentLayoutId(ref.target)) else ref.target.forProperty(kind)
        require(arguments.keys.all { it in ref.arguments.indices }) { "Unknown type argument index for $ref" }
        val types = (concrete ?: declared)?.edgeArguments().orEmpty()
        return StoredTypeRef(target, nullable, kind, ref.arguments.mapIndexed { index, child ->
            arguments[index]?.resolve(registry, owner, child, types.getOrNull(index)) ?: child
        })
    }
}

private fun KType.edgeArguments(): List<KType?> {
    val klass = classifier as? KClass<*> ?: return emptyList()
    return fixedCollectionArgumentTypes(klass).ifEmpty {
        arguments.map { if (it.variance == KVariance.IN) null else it.type }
    }
}

// Exact revisions and reference histories can denote the same Kotlin classifier.
private fun TypeRefTarget.classifierIdentity(): Any = when (this) {
    is TypeRefTarget.Layout -> id.objectId
    is TypeRefTarget.History -> objectId
    else -> this
}

private fun TypeBound.sameDeclaration(other: TypeBound): Boolean =
    target.classifierIdentity() == other.target.classifierIdentity() && variance == other.variance &&
        isNullable == other.isNullable && kotlinCollectionClassifier == other.kotlinCollectionClassifier &&
        arguments.size == other.arguments.size && arguments.indices.all { arguments[it].sameDeclaration(other.arguments[it]) }

internal fun ClassRegistryBuilder.reflectedEdge(
    owner: KClass<*>, type: KType, stored: StoredTypeRef?, previousDeclaration: TypeBound? = null,
): StoredTypeRef {
    val classifier = type.classifier
    val inferred = when (classifier) {
        is KTypeParameter -> {
            val index = owner.typeParameters.indexOf(classifier)
            require(index >= 0) { "Unresolved type parameter $classifier on ${owner.java.name}" }
            TypeRef<Any>(TypeRefTarget.Parameter(index), type.isMarkedNullable, null)
        }
        is KClass<*> -> createTypeRef(classifier, type.isMarkedNullable)
        else -> error("Unsupported type $type")
    }
    val sameClassifier = previousDeclaration?.target?.classifierIdentity() == inferred.target.classifierIdentity()
    val nullable = if (sameClassifier && previousDeclaration?.isNullable == type.isMarkedNullable)
        stored?.isNullable ?: type.isMarkedNullable else type.isMarkedNullable
    if (sameClassifier && stored != null && stored.target.classifierIdentity() != inferred.target.classifierIdentity()) {
        // A narrowed generic target belongs to the original declaration and its argument types.
        val previous = requireNotNull(previousDeclaration)
        val current = declarationType(owner, type).copy(variance = previous.variance)
        if (previous.sameDeclaration(current))
            return refreshWireType(stored).copy(isNullable = nullable)
        return reflectedEdge(owner, type, null)
    }
    val sameWireClassifier = stored?.target?.classifierIdentity() == inferred.target.classifierIdentity()
    val kind = if (sameClassifier || sameWireClassifier) stored?.kind ?: inferred.typeKind else inferred.typeKind
    return StoredTypeRef(inferred.target.forProperty(kind), nullable, kind,
        type.edgeArguments().mapIndexed { index, argument ->
            val previous = previousDeclaration?.arguments?.getOrNull(index)
            val child = stored?.arguments?.getOrNull(index)
            when {
                argument != null -> reflectedEdge(owner, argument, child, previous)
                sameClassifier && child != null && (previous?.target == TypeRefTarget.Star || previous?.variance == KVariance.IN) -> refreshWireType(child)
                else -> StoredTypeRef(TypeRefTarget.Star, true, null)
            }
        })
}

/** Rebind exact inline dependencies to their current write layouts during schema construction. */
internal fun ClassRegistryBuilder.refreshWireType(ref: StoredTypeRef): StoredTypeRef {
    val target = ref.target
    val current = if (target is TypeRefTarget.Layout && ref.kind != TypeKind.Primitive)
        TypeRefTarget.Layout(currentLayoutId(TypeRefTarget.History(target.id.objectId))) else target
    return ref.copy(target = current, arguments = ref.arguments.map { refreshWireType(it) })
}
