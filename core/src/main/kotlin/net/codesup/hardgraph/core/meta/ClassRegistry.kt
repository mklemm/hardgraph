/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta

import net.codesup.hardgraph.core.meta.persistent.StoredTypeRef
import net.codesup.hardgraph.core.DataSource
import io.github.oshai.kotlinlogging.KotlinLogging
import net.codesup.hardgraph.core.meta.persistent.scalarFormat
import java.util.UUID
import net.codesup.hardgraph.core.store.IndexProvider
import net.codesup.hardgraph.core.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.core.meta.persistent.StoredClassLayout
import net.codesup.hardgraph.core.meta.persistent.StoredClassLayoutStructure
import net.codesup.hardgraph.core.meta.persistent.StoredClassRegistry
import net.codesup.hardgraph.core.meta.persistent.StoredPropertyLayout
import net.codesup.hardgraph.core.meta.persistent.wireFields
import net.codesup.hardgraph.core.meta.persistent.TransientDefault
import net.codesup.hardgraph.core.meta.persistent.requiresProvider
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.codecs.CodecRegistry
import net.codesup.hardgraph.core.codecs.CodecRegistryBuilder
import net.codesup.hardgraph.core.codecs.impl.resolvePropertyFields
import net.codesup.hardgraph.core.codecs.impl.ValueConstructorObjectBuilderFactory
import net.codesup.hardgraph.core.codecs.impl.LazyHydration
import net.codesup.hardgraph.core.codecs.impl.PrimitiveCodecs
import kotlin.reflect.KType
import kotlin.reflect.KVariance
import kotlin.reflect.KTypeParameter
import kotlin.reflect.KClass
import kotlin.reflect.full.isSubclassOf
import kotlin.reflect.jvm.jvmErasure

private val logger = KotlinLogging.logger("net.codesup.hardgraph.metadata")

/**
 * Resolves JVM classes to current write layouts and exact stored revision IDs to read layouts,
 * including historical replacement classes.
 *
 * @property classes Layouts supplied for the current model. Historical read bindings are resolved separately.
 */
class ClassRegistry internal constructor(
    val classes: List<ClassLayout<*>>,
    history: StoredClassRegistry?,
    bindings: Map<VersionId, Lazy<ClassLayout<*>>>,
    bindingClasses: Map<VersionId, KClass<*>>,
    formats: Map<PayloadEncoding.Codec, DataSource.(List<StoredTypeRef>) -> Any>,
    providers: Map<ProviderId, IndexProvider>,
    transientDefaults: (ProviderId) -> (() -> Any?),
    bindStored: (StoredClassLayout, Map<UUID, String>) -> ClassLayout<*>,
) {
    /** Schema inspection readers for registered current and historical SimpleCodec formats. */
    val scalarReaders = formats

    companion object {
        /** Constructs a registry from the classes and providers configured in [block]. */
        fun build(block: ClassRegistryBuilder.() -> Unit): ClassRegistry {
            return ClassRegistryBuilder().apply(block).build()
        }
        /** Binds the schema in [stored] to runtime classes and providers configured in [block]. */
        fun fromStored(stored: StoredClassRegistry, block: ClassRegistryBuilder.() -> Unit): ClassRegistry {
            return ClassRegistryBuilder(stored).apply(block).build()
        }
    }
    internal fun resolveTransientDefault(id: ProviderId) = supplierFor(id)

    private val supplierFor = transientDefaults
    private val indexProviders = providers
    internal fun indexProvider(id: ProviderId) = indexProviders[id]

    private val historicalClasses = bindingClasses
    private val storedHistory = history
    private val byId = classes.associateBy { it.id }
    private val byHistory = classes.associateBy { it.id.objectId }

    internal fun historyHead(target: TypeRefTarget.History): VersionId =
        byHistory[target.objectId]?.id ?: requireNotNull(storedHistory?.history(target.objectId)?.lastOrNull()?.id) {
            "Unknown class history ${target.objectId}"
        }

    internal fun needsDeferredHistoryCodec(target: TypeRefTarget.History): Boolean =
        target.objectId !in byHistory && historyHead(target) in providerLayouts

    /** Resolve the declared JVM type without constructing a codec for a different record's revision. */
    internal fun historyClass(target: TypeRefTarget.History): KClass<*> {
        val id = historyHead(target)
        byId[id]?.let { return it.kClass }
        historicalClasses[id]?.let { return it }
        val name = requireNotNull(storedHistory?.layout(id)).layout.className
        return try {
            Class.forName(name, false, javaClass.classLoader).kotlin
        } catch (missing: ClassNotFoundException) {
            throw IllegalArgumentException("No JVM binding for $name at layout $id", missing)
        }
    }

    private fun bindingNames(owner: VersionId): Map<UUID, String> =
        byHistory[owner.objectId]?.propertyLayouts?.associate { it.localId to it.prop.name }
            ?: storedHistory?.history(owner.objectId)?.lastOrNull()?.layout?.propertyLayouts.orEmpty()
                .associate { it.localId to it.name }

    internal fun currentPropertyName(owner: VersionId, localId: UUID): String? =
        bindingNames(owner)[localId]

    private val byClass = classes.associateBy { it.kClass }
    private val byName = classes.associateBy { it.kClass.java.name }
    private val deferredReads = history?.classLayouts.orEmpty()
        .filter { it.id !in bindings && it.layout.className !in byName }
        .associate { stored -> stored.id to lazy { bindStored(stored, bindingNames(stored.id)) } }

    private val providerLayouts = history?.classLayouts.orEmpty().filter { it.layout.requiresProvider }.mapTo(mutableSetOf()) { it.id }

    private val historicalById = buildMap {
        for ((id, layout) in bindings) put(id, layout)
        for (head in history?.currentLayouts()?.values.orEmpty()) {
            for (version in generateSequence(head) { it.previousVersion }) {
                if (version.id in bindings || version.id in deferredReads) continue
                val current = byName.getValue(head.layout.className)
                if (version.id != current.id) put(version.id, lazy {
                    if (version.id in providerLayouts || head.id in providerLayouts || current.updatedVersion?.layout?.requiresProvider == true)
                        bindStored(version, bindingNames(version.id))
                    else current.historicalLayout(version, supplierFor = supplierFor)
                })
            }
        }
    }

    // Validate after resolving the layout so self-referential fields can inspect its JVM class.
    private val validatedReads = (deferredReads + historicalById).mapValues { (_, deferred) ->
        lazy { deferred.value.also(::validateReadFields) }
    }

    private val lazyProperties = classes.flatMap { layout ->
        layout.propertyLayouts.filter { it.lazyRead }.map { PropertyId(layout.id.objectId, it.localId) }
    }.toSet()

    internal fun isLazyProperty(layout: ClassLayout<*>, property: PropertyLayout<*, *>): Boolean =
        property.lazyRead || lazyProperties.isNotEmpty() &&
            (PropertyId(layout.id.objectId, property.localId) in lazyProperties ||
                descriptor(layout.id).propertyOrder.any { it.localId == property.localId && it in lazyProperties })

    init {
        for (layout in classes) for (property in layout.propertyLayouts.filter { it.lazyRead }) {
            val direct = property.type.typeKind.isReferenceKind() &&
                layout.objectBuilderFactory is ValueConstructorObjectBuilderFactory<*> &&
                LazyHydration.forClass(layout.kClass)?.supports(property.prop.name) == true
            val elements = property.type.typeKind == TypeKind.ValueType &&
                property.prop.returnType.jvmErasure in setOf(List::class, Set::class) &&
                property.type.arguments.singleOrNull()?.typeKind.isReferenceKind()
            if (property.transientDefault != null || property.isVar ||
                layout.payloadEncoding != PayloadEncoding.OrderedProperties ||
                !layout.codecFactory.usesPropertyBuilder || !(direct || elements)) {
                val failure = IllegalArgumentException(
                    "Cannot lazily hydrate ${layout.kClass.java.name}.${property.prop.name}: expected an enhanced reference or a List/Set of references"
                )
                logger.error { failure.message }
                throw failure
            }
        }
        for (layout in classes) {
            logger.debug { "Registered metadata layout ${layout.kClass.java.name} at ${layout.id}" }
        }
        val transientIds = classes.flatMap { layout ->
            layout.propertyLayouts.filter { it.transientDefault != null }.map { PropertyId(layout.id.objectId, it.localId) }
        }.toSet()
        if (transientIds.isNotEmpty()) for (layout in classes) {
            if (layout.propertyLayouts.any { it.transientDefault != null } ||
                descriptor(layout.id).propertyOrder.any { it in transientIds }) validateReadFields(layout)
        }
        for ((id, binding) in bindings) {
            require(id !in byId) { "Layout $id claimed by both a historical binding and ${byId[id]?.kClass?.java?.name}" }
            if (id !in providerLayouts) validateReadFields(binding.value)
        }
    }

    private fun <T : Any> validateReadFields(layout: ClassLayout<T>) {
        if (layout.payloadEncoding == PayloadEncoding.OrderedProperties && layout.codecFactory.usesPropertyBuilder &&
            !layout.kClass.isAbstract && !layout.kClass.java.isInterface) {
            layout.objectBuilderFactory.validateReadBinding(layout, layout.resolvePropertyFields(this)
                .filter { it.transientDefault != TransientDefault.Declared }.map { it.prop })
        }
        for (field in layout.propertyLayouts) {
            require(acceptsStoredType(layout.kClass, field.prop.returnType, field.declaredType)) {
                "Incompatible property ${layout.kClass.java.name}.${field.prop.name} for layout ${layout.id}"
            }
        }
    }

    private fun acceptsStoredType(owner: KClass<*>, target: KType, stored: TypeBound, reverse: Boolean = false): Boolean {
        val narrowsNullability = if (reverse) target.isMarkedNullable && !stored.isNullable else stored.isNullable && !target.isMarkedNullable
        if (narrowsNullability && target.classifier !is KTypeParameter) return false
        return when (val ref = stored.target) {
            TypeRefTarget.Star -> true
            is TypeRefTarget.Parameter -> owner.typeParameters.getOrNull(ref.index) == target.classifier
            is TypeRefTarget.Layout, is TypeRefTarget.History -> {
                val bound = when (ref) {
                    is TypeRefTarget.History -> historyClass(ref)
                    is TypeRefTarget.Layout -> PrimitiveCodecs.classFor(ref.id) ?: (byId[ref.id] ?:
                        historicalById[ref.id]?.value ?: deferredReads[ref.id]?.value)?.kClass ?: return false
                    else -> error("Expected a concrete type")
                }
                val declared = target.classifier as? KClass<*> ?: return false
                val compatible = if (reverse) declared.isSubclassOf(bound) else bound.isSubclassOf(declared)
                if (!compatible) return false
                val args = target.arguments
                args.isEmpty() || (args.size == stored.arguments.size && args.indices.all { index ->
                    val projection = args[index]
                    val argument = projection.type
                    val persisted = stored.arguments[index]
                    argument == null || (persisted.target != TypeRefTarget.Star &&
                        (persisted.variance == KVariance.INVARIANT || projection.variance == persisted.variance) &&
                        acceptsStoredType(owner, argument, persisted, reverse xor (projection.variance == KVariance.IN)))
                })
            }
        }
    }

    /** Stored fields in payload order, with inherited generic declarations bound to this revision. */
    fun fieldsInWireOrder(layout: ClassLayout<*>): List<StoredPropertyLayout> =
        descriptor(layout.id).wireFields(layout.id, ::descriptor).map { it.field }

    internal fun descriptor(id: VersionId): StoredClassLayoutStructure =
        byId[id]?.updatedVersion?.layout ?: requireNotNull(storedHistory?.layout(id)) { "Missing layout $id" }.layout

    internal fun requireWritableLayout(id: VersionId) {
        require(id in byId) { "Historical binding for layout $id is read-only" }
    }

    internal fun layoutById(typeId: VersionId): ClassLayout<*>? = byId[typeId] ?: validatedReads[typeId]?.value

    internal fun hasLayoutFor(kClass: KClass<out Any>): Boolean = byClass.containsKey(kClass)

    /** Returns the registered layout for [kClass]. Throws [IllegalArgumentException] for an unregistered class. */
    fun <T : Any> layoutFor(kClass: KClass<T>): ClassLayout<T> {
        val layout = requireNotNull(byClass[kClass]) { "Unregistered class ${kClass.qualifiedName}" }
        @Suppress("UNCHECKED_CAST")
        return layout as ClassLayout<T>
    }

    /** Resolves an exact layout target or the current head of a history target in [type]. */
    fun <T : Any> layoutFor(type: TypeRef<T>): ClassLayout<T> {
        val id = (type.target as? TypeRefTarget.History)?.let(::historyHead) ?: type.typeId
        val layout = requireNotNull(layoutById(id)) { "Unknown type ID $id" }
        @Suppress("UNCHECKED_CAST")
        return layout as ClassLayout<T>
    }

    internal fun <T : Any> runtimeLayoutFor(typeId: VersionId, declaredClass: KClass<T>): ClassLayout<out T> {
        val layout = requireNotNull(layoutById(typeId)) { "Unknown encoded type ID $typeId" }
        require(layout.kClass.isSubclassOf(declaredClass)) {
            "Type ID $typeId resolves to ${layout.kClass.qualifiedName}, expected a subtype of ${declaredClass.qualifiedName}"
        }
        @Suppress("UNCHECKED_CAST")
        return layout as ClassLayout<out T>
    }

    internal fun isDeferredLayout(layout: ClassLayout<*>): Boolean = (deferredReads[layout.id] ?: historicalById[layout.id])?.value === layout

    internal fun layoutsForCodecs(): List<ClassLayout<*>> = classes + historicalById.filterKeys { it !in providerLayouts }.values.map { it.value }.filter {
        it.payloadEncoding.scalarFormat == null && byClass[it.kClass]?.payloadEncoding?.scalarFormat == null
    }

    private val codecs by lazy { CodecRegistryBuilder(this).build() }

    /** Returns this registry's shared codec registry, initializing it on first use. */
    fun createCodecs(): CodecRegistry = codecs
}
