/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.api.meta

import net.codesup.hardgraph.api.meta.persistent.InlineTypeTag
import net.codesup.hardgraph.api.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.api.meta.persistent.StoredClassLayout
import net.codesup.hardgraph.api.meta.persistent.StoredPropertyLayout
import net.codesup.hardgraph.api.store.VersionId
import net.codesup.hardgraph.api.IdentityManager
import net.codesup.hardgraph.api.codecs.ClassValueCodec
import net.codesup.hardgraph.api.codecs.CodecRegistryBuilder
import net.codesup.hardgraph.api.codecs.CodecFactory
import net.codesup.hardgraph.api.codecs.ObjectBuilderFactory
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
