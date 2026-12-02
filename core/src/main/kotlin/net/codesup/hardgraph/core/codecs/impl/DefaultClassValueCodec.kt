/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs.impl

import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.DataSink
import net.codesup.hardgraph.core.DataSource
import net.codesup.hardgraph.core.codecs.ClassValueCodec
import net.codesup.hardgraph.core.codecs.CodecContext
import net.codesup.hardgraph.core.codecs.BuilderInput
import net.codesup.hardgraph.core.codecs.BuilderValue
import net.codesup.hardgraph.core.codecs.ObjectBuilder
import net.codesup.hardgraph.core.codecs.CodecArgument
import net.codesup.hardgraph.core.codecs.DecodedValue
import net.codesup.hardgraph.core.meta.ClassLayout
import net.codesup.hardgraph.core.meta.PropertyLayout
import net.codesup.hardgraph.core.meta.persistent.TransientDefault
import net.codesup.hardgraph.core.meta.persistent.orderedFields
import net.codesup.hardgraph.core.meta.ClassRegistry
import kotlin.reflect.KProperty1
import kotlin.reflect.full.memberProperties
import net.codesup.hardgraph.core.meta.TypeKind
import net.codesup.hardgraph.core.meta.isReferenceKind
import kotlin.reflect.jvm.jvmErasure

/**
 * Writes properties in layout order and supplies decoded field values to the object builder,
 * including fields inherited from stored supertype layouts.
 *
 * @property supportedClassLayout Layout that binds persistent property slots to the runtime class.
 * @param registry Registry used to resolve field layouts and inherited properties.
 */
class DefaultClassValueCodec<T : Any>(
    override val supportedClassLayout: ClassLayout<T>,
    registry: ClassRegistry? = null,
) : ClassValueCodec<T> {
    private val hydration by lazy { LazyHydration.forClass(supportedClassLayout.kClass) }
    private val fields = registry?.let { lazy { supportedClassLayout.resolvePropertyFields(it) } }

    private fun readFields(registry: ClassRegistry): List<PropertyLayout<T, *>> {
        val properties = fields?.value ?: supportedClassLayout.resolvePropertyFields(registry)
        supportedClassLayout.objectBuilderFactory.validateReadBinding(supportedClassLayout, properties.filter { it.transientDefault != TransientDefault.Declared }.map { it.prop })
        return properties
    }

    private val boundFields = registry?.let { lazy { readFields(it) } }

    override fun encode(context: CodecContext, value: T, sink: DataSink, arguments: List<CodecArgument<*>>) {
        for (property in fields?.value ?: supportedClassLayout.resolvePropertyFields(context.classRegistry)) {
            if (property.transientDefault == null) encodeProperty(context, property, value, sink, arguments)
        }
    }

    override fun decode(context: CodecContext, id: VersionId, source: DataSource, arguments: List<CodecArgument<*>>): T =
        context.readCache.withScope {
            val properties = boundFields?.value ?: readFields(context.classRegistry)
            val builder = supportedClassLayout.objectBuilderFactory.objectBuilder(supportedClassLayout)
            context.beginObject(id, builder, BuilderInput(arguments))
            for (property in properties) decodeProperty(context, property, source, builder, arguments)
            builder.build()
        }

    override fun <Child : T> decodeInto(
        context: CodecContext,
        source: DataSource,
        objectBuilder: ObjectBuilder<Child>,
        arguments: List<CodecArgument<*>>,
    ) {
        for (property in fields?.value ?: supportedClassLayout.resolvePropertyFields(context.classRegistry)) {
            decodeProperty(context, property, source, objectBuilder, arguments)
        }
    }

    private fun <V : Any> encodeProperty(
        context: CodecContext, property: PropertyLayout<T, V>, value: T, sink: DataSink, arguments: List<CodecArgument<*>>,
    ) {
        val argument = property.typeLayout.bind(context, arguments, property.prop.returnType.jvmErasure)
        val codec = context.typeRefCodec(argument)
        val slot = hydration?.readSlot(value, property.prop.name)
        if (slot != null && codec.writeDeferred(context, argument, slot, sink)) return
        codec.encodeChecked(context, argument, supportedClassLayout.objectBuilderFactory.readProperty(value, property.prop), sink)
    }

    private fun <Child : T, V : Any> decodeProperty(
        context: CodecContext, property: PropertyLayout<T, V>, source: DataSource, builder: ObjectBuilder<Child>,
        arguments: List<CodecArgument<*>>,
    ) {
        if (property.transientDefault != null) {
            builder.acceptTransient(property)
            return
        }
        val argument = property.typeLayout.bind(context, arguments, property.prop.returnType.jvmErasure)
        val codec = context.typeRefCodec(argument)
        val lazy = context.supportsDeferredReferences && context.classRegistry.isLazyProperty(supportedClassLayout, property)
        if (lazy && builder is ValueConstructorObjectBuilder<*> && argument.type.typeKind.isReferenceKind() &&
            builder.supportsDeferred(property.prop.name)) {
            val slot = codec.decodeDeferred(context, argument, source)
            if (slot != null) {
                @Suppress("UNCHECKED_CAST")
                (builder as ValueConstructorObjectBuilder<Child>).defer(property.prop, slot)
            } else {
                builder.accept(BuilderValue.Property(property, DecodedValue(argument, null)))
            }
            return
        }
        val decoded = if (lazy && argument.type.typeKind == TypeKind.ValueType &&
            (argument.codec.valueClass == List::class || argument.codec.valueClass == Set::class) &&
            argument.arguments.singleOrNull()?.type?.typeKind.isReferenceKind()
        ) codec.decodeLazySequence(context, argument, source) else codec.decodeSlot(context, argument, source)
        builder.accept(BuilderValue.Property(property, decoded))
    }
}

/** Resolves the runtime properties, including inherited and transient fields, in builder input order. */
fun <T : Any> ClassLayout<T>.resolvePropertyFields(registry: ClassRegistry): List<PropertyLayout<T, *>> {
    val descriptor = registry.descriptor(id)
    if (descriptor.propertyOrder.isEmpty()) return propertyLayouts
    val aliasAccessors by lazy { kClass.memberProperties.associateBy { it.name } }
    return descriptor.orderedFields(id, registry::descriptor).map { (ownerId, field) ->
        if (ownerId == id) return@map propertyLayouts.single { it.localId == field.localId }
        val prop = if (descriptor.className == kClass.java.name) {
            val owner = requireNotNull(registry.layoutById(ownerId))
            require(owner.kClass.java.isAssignableFrom(kClass.java)) {
                "Inherited field ${field.name} requires ${owner.kClass.java.name} on ${kClass.java.name}"
            }
            @Suppress("UNCHECKED_CAST")
            (owner.propertyLayouts.single { it.localId == field.localId }.prop as KProperty1<T, Any?>)
        } else {
            // A historical replacement can bind even when the original base class is unavailable.
            registry.currentPropertyName(ownerId, field.localId)?.let(aliasAccessors::get) ?: aliasAccessors.getValue(field.name)
        }
        PropertyLayout(prop, field, field.defaultSupplierId?.let(registry::resolveTransientDefault))
    }
}
