/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs

import net.codesup.hardgraph.core.DataSink
import net.codesup.hardgraph.core.DataSource
import net.codesup.hardgraph.core.meta.ClassModality
import net.codesup.hardgraph.core.meta.TypeKind
import net.codesup.hardgraph.core.meta.persistent.getStoredTypeRefs
import net.codesup.hardgraph.core.meta.persistent.putStoredTypeRefs
import net.codesup.hardgraph.core.meta.persistent.toTypeRef
import net.codesup.hardgraph.core.meta.persistent.toStoredTypeRef
import net.codesup.hardgraph.core.meta.TypeRefTarget
import net.codesup.hardgraph.core.store.getVersionId
import net.codesup.hardgraph.core.store.putVersionId
import net.codesup.hardgraph.core.meta.persistent.InlineTypeTag
import kotlin.reflect.full.cast

/** Applies a type reference's storage and nullability rules to a value codec. */
sealed class TypeRefCodec {

    /** Writes [input] according to the bound storage kind in [value], adding a presence marker for a nullable slot. */
    fun <T : Any> encode(context: CodecContext, value: CodecArgument<T>, input: T?, sink: DataSink) {
        if (value.type.isNullable) {
            sink.nullable(input) { encodeValue(context, value, it, this) }
        } else {
            encodeValue(context, value, requireNotNull(input) { "Null value for ${value.codec.valueClass.qualifiedName}" }, sink)
        }
    }

    /** Encodes a slot from an erased container after checking its value against the bound class. */
    fun <T : Any> encodeChecked(context: CodecContext, value: CodecArgument<T>, input: Any?, sink: DataSink) =
        encode(context, value, input?.let(value.codec.valueClass::cast), sink)

    /** Reads a slot using the bound storage kind in [value], returning null for an absent nullable value. */
    fun <T : Any> decode(context: CodecContext, value: CodecArgument<T>, source: DataSource): T? =
        if (value.type.isNullable) source.nullable { decodeValue(context, value, this) } else decodeValue(context, value, source)

    internal fun <T : Any> decodeSlot(context: CodecContext, argument: CodecArgument<T>, source: DataSource): DecodedValue<T> =
        DecodedValue(argument, decode(context, argument, source))

    /** Writes the body of a present slot after the caller has handled its nullability. */
    protected abstract fun <T : Any> encodeValue(context: CodecContext, value: CodecArgument<T>, input: T, sink: DataSink)
    /** Reads the body of a present slot after the caller has handled its nullability. */
    protected abstract fun <T : Any> decodeValue(context: CodecContext, value: CodecArgument<T>, source: DataSource): T

    companion object {
        internal fun forArgument(value: CodecArgument<*>): TypeRefCodec = when (requireNotNull(value.type.typeKind) { "A bound type reference requires a type kind" }) {
            TypeKind.Primitive -> PrimitiveTypeRefCodec
            TypeKind.ReferenceType -> ReferenceTypeRefCodec
            TypeKind.SoftReferenceType -> SoftReferenceTypeRefCodec
            TypeKind.ValueType -> if (value.classLayout().inlineTypeTag == InlineTypeTag.RuntimeLayoutVersionId) {
                OpenValueTypeRefCodec
            } else {
                FinalValueTypeRefCodec
            }
        }
    }
}

private object PrimitiveTypeRefCodec : TypeRefCodec() {
    override fun <T : Any> encodeValue(context: CodecContext, value: CodecArgument<T>, input: T, sink: DataSink) =
        value.codec.encode(context, input, sink, value.arguments)

    override fun <T : Any> decodeValue(context: CodecContext, value: CodecArgument<T>, source: DataSource): T =
        value.codec.decode(context, inlineObjectId, source, value.arguments)
}

private object ReferenceTypeRefCodec : TypeRefCodec() {
    override fun <T : Any> encodeValue(context: CodecContext, value: CodecArgument<T>, input: T, sink: DataSink) {
        val runtime = context.forRuntimeValue(value, input)
        context.writeHardReference(sink, context.storeOrReferenceChecked(input, runtime))
    }

    override fun <T : Any> decodeValue(context: CodecContext, value: CodecArgument<T>, source: DataSource): T =
        context.loadReference(source.getVersionId(), value)
}

private object SoftReferenceTypeRefCodec : TypeRefCodec() {
    override fun <T : Any> encodeValue(context: CodecContext, value: CodecArgument<T>, input: T, sink: DataSink) {
        val runtime = context.forRuntimeValue(value, input)
        sink.putUuid(context.storeOrReferenceChecked(input, runtime).objectId)
    }

    override fun <T : Any> decodeValue(context: CodecContext, value: CodecArgument<T>, source: DataSource): T =
        context.loadReference(context.requireLatestId(source.getUuid()), value)
}

private object FinalValueTypeRefCodec : TypeRefCodec() {
    override fun <T : Any> encodeValue(context: CodecContext, value: CodecArgument<T>, input: T, sink: DataSink) {
        val layout = value.classLayout()
        if (layout.modality == ClassModality.Open && !layout.kClass.java.isEnum) {
            require(input.javaClass == layout.kClass.java) {
                "Final inline ${layout.kClass.java.name} cannot encode subtype ${input.javaClass.name}"
            }
        }
        context.storeClassLayout(layout)
        context.withInlineValue(input) { value.codec.encode(context, input, sink, value.arguments) }
    }

    override fun <T : Any> decodeValue(context: CodecContext, value: CodecArgument<T>, source: DataSource): T =
        value.codec.decode(context, inlineObjectId, source, value.arguments)
}

private object OpenValueTypeRefCodec : TypeRefCodec() {
    override fun <T : Any> encodeValue(context: CodecContext, value: CodecArgument<T>, input: T, sink: DataSink) {
        val runtime = context.forRuntimeValue(value, input)
        sink.putVersionId(runtime.type.typeId)
        if (runtime.type.typeId != value.type.typeId) {
            sink.putStoredTypeRefs(runtime.type.arguments.map { it.toStoredTypeRef() })
            runtime.type.arguments.forEach(context::storeTypeDependencies)
        }
        context.storeClassLayout(runtime.classLayout())
        context.withInlineValue(input) { encodeRuntimeValue(context, runtime, input, sink) }
    }

    override fun <T : Any> decodeValue(context: CodecContext, value: CodecArgument<T>, source: DataSource): T {
        val runtimeId = source.getVersionId()
        val runtime = if (runtimeId == value.type.typeId) value else {
            context.classRegistry.runtimeLayoutFor(runtimeId, value.codec.valueClass)
            context.argumentFor(value.type.copy(target = TypeRefTarget.Layout(runtimeId),
                arguments = source.getStoredTypeRefs().map { it.toTypeRef<Any>() }))
        }
        return runtime.codec.decode(context, inlineObjectId, source, runtime.arguments)
    }

    private fun <V : Any> encodeRuntimeValue(context: CodecContext, runtime: CodecArgument<V>, input: Any, sink: DataSink) {
        runtime.codec.encode(context, runtime.codec.valueClass.cast(input), sink, runtime.arguments)
    }
}
