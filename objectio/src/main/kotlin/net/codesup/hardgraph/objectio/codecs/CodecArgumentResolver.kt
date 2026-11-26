/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.objectio.meta.*
import net.codesup.hardgraph.objectio.store.VersionId
import kotlin.reflect.KClass

internal class CodecArgumentResolver(
    private val classRegistry: ClassRegistry,
    private val codecRegistry: CodecRegistry,
    private val deferHistoryCodecs: () -> Boolean,
) {
    private val historyReadCodecs = mutableMapOf<Pair<VersionId, Boolean>, ClassValueCodec<*>>()

    fun <T : Any> codecFor(type: KClass<T>): ClassValueCodec<T> =
        codecRegistry.requireCodec(classRegistry.layoutFor(type))

    fun <T : Any> bindArgument(
        type: TypeRef<T>, arguments: List<CodecArgument<*>>, expectedClass: KClass<*> = Any::class,
    ): CodecArgument<T> = when (val target = type.target) {
        is TypeRefTarget.History, is TypeRefTarget.Layout -> bind(type, arguments)
        is TypeRefTarget.Parameter -> {
            val binding = arguments.getOrNull(target.index)
                ?: throw IllegalArgumentException("Unbound type parameter ${target.index}")
            require(expectedClass.javaObjectType.isAssignableFrom(binding.codec.valueClass.javaObjectType)) {
                "Type parameter ${target.index} requires ${expectedClass.qualifiedName}"
            }
            val kind = type.typeKind ?: binding.type.typeKind
            require((kind == TypeKind.Primitive) == (binding.type.typeKind == TypeKind.Primitive)) {
                "Incompatible type kind $kind for parameter ${target.index}"
            }
            @Suppress("UNCHECKED_CAST")
            val typed = binding as CodecArgument<T>
            typed.copy(type = typed.type.copy(isNullable = type.isNullable || typed.type.isNullable, typeKind = kind))
        }
        TypeRefTarget.Star -> throw IllegalArgumentException("Cannot bind a star projection to a value codec")
    }

    fun <T : Any> bind(
        type: TypeRef<T>, parentArguments: List<CodecArgument<*>> = emptyList(),
    ): CodecArgument<T> {
        if (type.typeKind == TypeKind.Primitive) {
            require(type.arguments.isEmpty()) { "A primitive type cannot have arguments" }
            return CodecArgument(type, PrimitiveCodecs.codecFor(type), emptyList())
        }
        val history = type.target as? TypeRefTarget.History
        val hasStars = type.arguments.hasStars()
        if (history != null && deferHistoryCodecs() && (hasStars || classRegistry.needsDeferredHistoryCodec(history))) {
            // The header selects the read codec. Binding the head here would require its provider
            // even when the referenced record was written with an older, available provider.
            // Carry stars to that exact layout so its factory can decide whether it needs delegates.
            val id = classRegistry.historyHead(history)
            @Suppress("UNCHECKED_CAST")
            val codec = historyReadCodecs.getOrPut(id to hasStars) {
                HistoryReadCodec(classRegistry.historyClass(history) as KClass<T>) {
                    codecForArguments(classRegistry.layoutFor(type), hasStars)
                }
            } as ClassValueCodec<T>
            val delegates = if (hasStars) emptyList() else type.arguments.map { bindArgument(it, parentArguments) }
            val refs = if (hasStars) type.arguments else delegates.map { it.type }
            return CodecArgument(type.copy(target = TypeRefTarget.Layout(id), arguments = refs), codec, delegates)
        }
        val layout = classRegistry.layoutFor(type)
        val refs = type.arguments.ifEmpty { layout.fixedCollectionArguments }
        validateArity(layout, refs.size)
        val unbound = refs.hasStars()
        val codec = codecForArguments(layout, unbound)
        val delegates = if (unbound) emptyList() else refs.map { bindArgument(it, parentArguments) }
        val resolved = type.copy(target = TypeRefTarget.Layout(layout.id),
            arguments = if (unbound) refs else delegates.map { it.type })
        return CodecArgument(resolved, codec, delegates)
    }

    private fun List<TypeRef<*>>.hasStars(): Boolean = any { it.target == TypeRefTarget.Star }

    private fun <T : Any> codecForArguments(layout: ClassLayout<T>, hasStars: Boolean): ClassValueCodec<T> {
        require(!hasStars || layout.codecFactory.acceptsUnboundStarProjections) {
            "Cannot bind a star projection for ${layout.kClass.qualifiedName} at layout ${layout.id}"
        }
        return codecRegistry.requireCodec(layout)
    }

    fun <T : Any> bindClassCodec(codec: ClassValueCodec<T>, arguments: List<CodecArgument<*>>): CodecArgument<T> {
        val layout = codec.supportedClassLayout
        val delegates = if (arguments.isEmpty()) {
            layout.fixedCollectionArguments.map { bind(it) }
        } else {
            arguments
        }
        validateArity(layout, delegates.size)
        val refs = delegates.map { it.type }
        return CodecArgument(TypeRef(layout.id, false, layout.kind, refs), codec, delegates)
    }

    internal fun <T : Any> forRuntimeValue(argument: CodecArgument<T>, value: T): CodecArgument<out T> {
        val runtimeClass = value.storedObjectClass()
        if (runtimeClass != argument.codec.valueClass) {
            val factory = argument.classLayout().codecFactory
            if (factory.useDeclaredType(argument, runtimeClass, classRegistry.hasLayoutFor(runtimeClass))) return argument
        }
        return forRuntimeId(argument, classRegistry.layoutFor(runtimeClass).id)
    }

    internal fun <T : Any> forRuntimeId(
        argument: CodecArgument<T>, typeId: VersionId,
    ): CodecArgument<out T> {
        val declared = argument.type
        if (typeId == declared.typeId && !declared.arguments.hasStars()) return argument
        val declaredClass = argument.codec.valueClass
        val layout = classRegistry.runtimeLayoutFor(typeId, declaredClass)
        val arguments = when {
            layout.kClass == declaredClass -> argument.arguments
            layout.fixedCollectionArguments.isNotEmpty() -> layout.fixedCollectionArguments.map { bind(it) }
            else -> classRegistry.runtimeTypeArguments(argument, layout)
        }
        val refs = if (layout.kClass == declaredClass) declared.arguments else arguments.map { it.type }
        validateArity(layout, refs.size)
        return CodecArgument(
            TypeRef(TypeRefTarget.Layout(layout.id), declared.isNullable, declared.typeKind, refs),
            codecForArguments(layout, refs.hasStars()),
            arguments,
        )
    }

    private fun validateArity(layout: ClassLayout<*>, count: Int) {
        val expected = layout.codecArgumentCount
        require(count == expected) { "${layout.kClass.qualifiedName} requires $expected type arguments, got $count" }
    }
}

/** Supplies a declared class for reference checks while deferring the head's provider until its payload is used. */
private class HistoryReadCodec<T : Any>(
    override val valueClass: KClass<T>,
    resolve: () -> ClassValueCodec<T>,
) : ClassValueCodec<T> {
    private val delegate by lazy(resolve)
    override val supportedClassLayout get() = delegate.supportedClassLayout
    override fun encode(context: CodecContext, value: T, sink: DataSink, arguments: List<CodecArgument<*>>) =
        delegate.encode(context, value, sink, arguments)
    override fun decode(context: CodecContext, id: VersionId, source: DataSource, arguments: List<CodecArgument<*>>) =
        delegate.decode(context, id, source, arguments)
}
