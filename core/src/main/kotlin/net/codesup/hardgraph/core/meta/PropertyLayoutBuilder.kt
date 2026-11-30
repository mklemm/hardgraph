/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta

import net.codesup.hardgraph.core.codecs.impl.PrimitiveCodecs.idFor
import net.codesup.hardgraph.core.meta.persistent.StoredClassLayout
import net.codesup.hardgraph.core.meta.persistent.TransientDefault
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.jvm.javaField
import java.util.UUID
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import net.codesup.hardgraph.core.meta.persistent.toTypeRef

/**
 * Configures a property’s storage kind and overrides for nested generic arguments, including
 * hard and soft object references.
 *
 * @property property Reflected declaration whose wire binding and rename history this builder configures.
 */
class PropertyLayoutBuilder<P : Any, T : Any> internal constructor(
    private val classRegistryBuilder: ClassRegistryBuilder,
    private val owner: KClass<P>,
    val property: KProperty1<P, T?>,
    private val predecessor: StoredClassLayout?,
    private val newLocalId: UUID,
) {
    private val edge = TypeRefLayoutBuilder()

    internal var transient: Boolean? = null
        private set
    private var supplierId: ProviderId? = null
        private set

    /**
     * Keeps the property in the ordered schema and omits its value from the stored payload.
     * The schema records how to obtain the value when reconstructing an instance.
     *
     * With `transient()`, the currently bound class supplies its declared default. For example,
     * changing a constructor default from 15 to 20 makes older revisions that used the declared
     * default read back as 20. Changing only the expression does not create a schema revision.
     * Without a declared default, a nullable property receives null and a required property fails registration.
     */
    fun transient() {
        transient = true
        supplierId = null
    }

    /** Uses the supplier registered for [id] each time this schema revision is reconstructed. */
    fun transient(id: ProviderId) {
        transient = true
        supplierId = id
    }

    /** Registers [defaultValue] and selects [id] for this field. Use a new version for changed behavior. */
    fun transient(id: ProviderId, defaultValue: () -> T?) {
        classRegistryBuilder.transientDefaultProvider(id, defaultValue)
        transient(id)
    }

    /** Restores payload storage for a previously transient declaration. */
    fun persistent() {
        transient = false
        supplierId = null
    }

    private var previousName: String? = null

    /** Carries the predecessor declaration's identity and wire configuration into this property. */
    fun renamedFrom(name: String) {
        require(name.isNotBlank()) { "Expected a predecessor name for ${owner.java.name}.${property.name}" }
        require(previousName == null || previousName == name) { "Conflicting rename hints for $property" }
        previousName = name
    }

    /** Applies [configure] to the property's wire type and its nested type arguments. */
    fun type(configure: TypeRefLayoutBuilder.() -> Unit) = edge.configure()

    /** Storage-kind override for the property itself, or null to keep its inferred or stored rule. */
    var typeKind: TypeKind?
        get() = edge.typeKind
        set(value) { edge.typeKind = value }

    /** Stores the target's history ID and resolves it to the latest visible revision when reading. */
    fun softReference() = softReference(false)
    /** Selects the latest visible revision during owner decoding. Optionally defers fetching it. */
    fun softReference(lazy: Boolean) {
        edge.softReference()
        lazyRead = lazy
    }

    /** Stores and retains the exact target revision. Optionally defers fetching it. */
    fun hardReference(lazy: Boolean = false) {
        edge.hardReference()
        lazyRead = lazy
    }

    /** Stores the payload inline and decodes it with the owner. */
    fun inlineValue() {
        edge.inlineValue()
        lazyRead = false
    }

    internal var lazyRead = false
        private set

    /** Controls deferred resolution for a reference or inline List or Set of references without changing its wire kind. */
    @JvmOverloads
    fun lazyResolution(enabled: Boolean = true) { lazyRead = enabled }

    /** Shorthand for configuring a kind at a nested argument path. */
    fun kind(kind: TypeKind, vararg path: Int) = edge.kind(kind, *path)

    /** Overrides a nested argument. At least one zero-based type argument index is required. */
    fun argumentTypeKind(kind: TypeKind, vararg path: Int) {
        require(path.isNotEmpty()) { "Expected a nonempty type argument path" }
        kind(kind, *path)
    }

    /**
     * Resolves the property's wire type, declared type and stable identity against the predecessor layout,
     * if present.
     */
    fun build(): PropertyLayout<P, T> {
        val fields = predecessor?.layout?.propertyLayouts.orEmpty()
        val current = fields.singleOrNull { it.name == property.name }
        val stored = previousName?.let { name ->
            val previous = fields.singleOrNull { it.name == name }
            require(predecessor == null || previous != null || current?.previousName == name) {
                "Unknown predecessor property ${owner.java.name}.$name"
            }
            require(current == null || previous == null || current.localId == previous.localId) {
                "Conflicting property identities for ${owner.java.name}.${property.name} and $name"
            }
            previous ?: current
        } ?: current
        val type = property.returnType
        val base = classRegistryBuilder.reflectedEdge(owner, type, stored?.type, stored?.declaredType)
        val ref = edge.resolve(classRegistryBuilder, owner, base, type).toTypeRef<T>()
        val declaration = classRegistryBuilder.declarationType(owner, type, propertyType = ref)
        val hasDefault = owner.hasPropertyDefault(property)
        val policy = when (transient) {
            false -> null
            null -> stored?.transientDefault
            true -> when {
                supplierId != null -> TransientDefault.Supplied
                hasDefault -> TransientDefault.Declared
                type.isMarkedNullable -> TransientDefault.Null
                else -> error("Transient property ${owner.java.name}.${property.name} requires a default supplier")
            }
        }
        require(policy != TransientDefault.Declared || hasDefault) { "Missing declared default for $property" }
        require(policy != TransientDefault.Null || type.isMarkedNullable) { "Transient null default incompatible with $property" }
        val provider = if (transient == null) stored?.defaultSupplierId else supplierId
        return PropertyLayout(property, TypeRefLayout(ref), declaration, localId = stored?.localId ?: newLocalId,
            previousName = previousName ?: stored?.previousName, hasDeclaredDefault = hasDefault,
            transientDefault = policy, defaultSupplierId = provider, defaultSupplier = provider?.let(classRegistryBuilder::resolveTransientDefault))
            .also { it.lazyRead = lazyRead }
    }
}

internal fun KClass<*>.hasPropertyDefault(property: KProperty1<*, *>): Boolean {
    val parameter = primaryConstructor?.parameters?.firstOrNull { it.name == property.name }
    if (parameter != null) return parameter.isOptional
    // Kotlin initializes concrete backing fields during construction, except for lateinit properties.
    return java.isAnnotationPresent(Metadata::class.java) && property.javaField != null &&
        !property.isLateinit && !property.isAbstract
}

/** Creates a primitive or current class layout reference for [kClass] with the requested nullability. */
fun <T : Any> ClassRegistryBuilder.createTypeRef(kClass: KClass<T>, isNullable: Boolean): TypeRef<T> {
    return idFor(kClass)?.let { TypeRef(it, isNullable, TypeKind.Primitive) } ?: classLayoutBuilder(kClass).let {
        require(it.historicClassName == null) { "Current layout refers to read-only binding ${kClass.java.name}" }
        TypeRef(it.id, isNullable, it.typeKind)
    }
}
