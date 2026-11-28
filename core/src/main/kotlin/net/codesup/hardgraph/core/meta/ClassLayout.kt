/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta

import net.codesup.hardgraph.core.meta.persistent.InlineTypeTag
import net.codesup.hardgraph.core.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.core.meta.persistent.StoredClassLayout
import net.codesup.hardgraph.core.meta.persistent.StoredPropertyLayout
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.IdentityManager
import net.codesup.hardgraph.core.codecs.ClassValueCodec
import net.codesup.hardgraph.core.codecs.CodecRegistryBuilder
import net.codesup.hardgraph.core.codecs.CodecFactory
import net.codesup.hardgraph.core.codecs.ObjectBuilderFactory
import java.util.*
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlin.reflect.full.declaredMemberProperties
import kotlin.reflect.full.memberProperties

/**
 * Binds an exact schema revision to its JVM class, properties, codec factory, construction
 * strategy, and identity manager.
 *
 * @author Mirko Klemm 2026-11-20
 *
 * @property versionId Exact schema revision bound to this runtime class.
 * @property kClass JVM class used to read or write instances through this binding.
 * @property kind Default storage rule for uses of this class in the model.
 * @property payloadEncoding Descriptor for the bytes making up the non-null payload.
 * @property inlineTypeTag Whether an inline occurrence includes the runtime layout revision.
 * @property propertyLayouts Persistent properties declared by this layout. Inherited declarations belong to their own layouts.
 * @property codecFactory Builds the codec for this exact schema revision and runtime binding.
 * @property objectBuilderFactory Selects persistent properties and supplies builders for reconstruction.
 * @property identityManager Obtains revision IDs for writes and associates decoded instances with their IDs.
 * @property updatedVersion Descriptor awaiting publication for a new or changed layout, or null when none is needed.
 * @property fixedCollectionArguments Concrete codec bindings inferred from a collection or array class with fixed element types.
 * @property typeParameters Generic parameter declarations in the order used by parameter targets.
 * @property supertypes Direct persistent supertype declarations with their generic arguments.
 * @property classKind Declaration category, such as class, interface or Kotlin object.
 * @property modality Declared final, open, abstract or sealed status, independent of the inline encoding policy.
 */
class ClassLayout<T : Any>(
    val versionId: VersionId,
    val kClass: KClass<T>,
    val kind: TypeKind,
    val payloadEncoding: PayloadEncoding,
    val inlineTypeTag: InlineTypeTag,
    val propertyLayouts: List<PropertyLayout<T, *>>,
    val codecFactory: CodecFactory<T>,
    val objectBuilderFactory: ObjectBuilderFactory<T>,
    val identityManager: IdentityManager<T>,
    val updatedVersion: StoredClassLayout?,
    val fixedCollectionArguments: List<TypeRef<*>> = emptyList(),
    val typeParameters: List<TypeParameter> = emptyList(),
    val supertypes: List<TypeBound> = emptyList(),
    val classKind: ClassKind = kClass.declarationKind(),
    val modality: ClassModality = kClass.declarationModality(),
) {
    /** Alias for [versionId], the exact schema revision of this binding. */
    val id: VersionId get() = versionId

    // Fixed-argument collections also carry their codec bindings in record headers. A historical
    // layout can receive these bindings from the header without having current write defaults.
    internal val codecArgumentCount: Int = when {
        typeParameters.isNotEmpty() -> typeParameters.size
        fixedCollectionArguments.isNotEmpty() -> fixedCollectionArguments.size
        payloadEncoding is PayloadEncoding.Content -> fixedCollectionArgumentTypes(kClass).size
        else -> 0
    }

    /** Uses this layout's configured factory to build its codec with [codecRegistryBuilder]. */
    fun createCodec(codecRegistryBuilder: CodecRegistryBuilder): ClassValueCodec<T> =
        codecFactory.createCodec(codecRegistryBuilder, this)

    internal fun copyWith(encoding: PayloadEncoding = payloadEncoding, revision: StoredClassLayout? = updatedVersion) = ClassLayout(
        versionId, kClass, kind, encoding, inlineTypeTag, propertyLayouts, codecFactory, objectBuilderFactory,
        identityManager, revision, fixedCollectionArguments, typeParameters, supertypes, classKind, modality,
    )

    internal fun historicalLayout(
        version: StoredClassLayout,
        bindingNames: Map<UUID, String> = propertyLayouts.associate { it.localId to it.prop.name },
    ): ClassLayout<T> {
        val members = if (kClass.java.name == version.layout.className) kClass.declaredMemberProperties else kClass.memberProperties
        val properties = members.associateBy { it.name }
        val boundNames = bindingNames.values.toSet()
        val historicalProperties = version.layout.propertyLayouts.map { stored ->
            val name = bindingNames[stored.localId] ?: stored.name.takeUnless { it in boundNames }
            val property = requireNotNull(properties[name]) {
                "Layout ${version.id} refers to missing property ${version.layout.className}.${stored.name}"
            }
            historicalProperty(property, stored)
        }
        return ClassLayout(
            version.id, kClass, version.layout.kind, version.layout.payloadEncoding, version.layout.inlineTypeTag, historicalProperties,
            codecFactory, objectBuilderFactory, identityManager, null, fixedCollectionArguments, version.layout.typeParameters, version.layout.supertypes,
            version.layout.classKind, version.layout.modality,
        )
    }

    private fun <V : Any> historicalProperty(
        property: KProperty1<T, V?>,
        stored: StoredPropertyLayout,
    ): PropertyLayout<T, V> = PropertyLayout(property, stored)
}

// Use the model type for enum entries and class literals regardless of their JVM implementation.
internal fun Any.storedObjectClass(): KClass<out Any> =
    when (this) {
        is Enum<*> -> declaringJavaClass.kotlin
        is KClass<*> -> KClass::class
        else -> this::class
    }
