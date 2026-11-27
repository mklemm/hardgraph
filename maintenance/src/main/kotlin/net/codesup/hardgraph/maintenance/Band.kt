/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.maintenance

import net.codesup.hardgraph.objectio.codecs.CodecFactory
import net.codesup.hardgraph.objectio.codecs.OverrideCodecFactory
import net.codesup.hardgraph.objectio.codecs.SimpleCodecAdapterFactory
import net.codesup.hardgraph.objectio.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.objectio.meta.persistent.StoredTypeRef
import net.codesup.hardgraph.maintenance.Band.Frame
import net.codesup.hardgraph.maintenance.Band.Cell
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.meta.TypeRefTarget
import java.util.UUID
import kotlin.reflect.KClass

internal sealed interface Band {
    val label: String
    data class Cell(override val label: String, val type: String, val size: String, val bytes: Int?, val color: String, val note: String? = null) : Band
    data class Frame(override val label: String, val members: List<Band>, val edge: Boolean = false, val propertyName: String? = null) : Band
}

internal fun TypeRef<*>.bind(args: List<TypeRef<*>>): TypeRef<*> {
    val parameter = target as? TypeRefTarget.Parameter
    if (parameter != null) {
        val bound = args.getOrNull(parameter.index) ?: return this
        return bound.copy(isNullable = isNullable || bound.isNullable, typeKind = typeKind ?: bound.typeKind)
    }
    return copy(arguments = arguments.map { it.bind(args) })
}

internal fun idFields() = listOf(scalar("objectId", UUID::class), scalar("revisionId", UUID::class))

internal fun scalar(label: String, type: KClass<*>): Cell {
    val (bytes, color) = when (type) {
        Boolean::class -> 1 to "#ead5e5"
        Byte::class -> 1 to "#efe1cd"
        UByte::class -> 1 to "#f5dfbb"
        Char::class -> 2 to "#d9e9b5"
        Short::class -> 2 to "#c8ded2"
        UShort::class -> 2 to "#d8d2ad"
        Int::class -> 4 to "#c5ddfa"
        UInt::class -> 4 to "#c1e6ef"
        Float::class -> 4 to "#f7d1be"
        Long::class -> 8 to "#d9cef1"
        ULong::class -> 8 to "#c7c5ea"
        Double::class -> 8 to "#f0c2c8"
        UUID::class -> 16 to "#bfe5da"
        else -> error("Missing diagram size for primitive $type")
    }
    return Cell(label, requireNotNull(type.simpleName), "$bytes ${if (bytes == 1) "byte" else "bytes"}", bytes, color)
}

internal fun argumentList(label: String, refs: List<StoredTypeRef>): Frame = Frame(label, buildList {
    add(scalar("Count ${refs.size}", Int::class))
    for (ref in refs) add(Frame("Type argument", buildList {
        add(scalar("Target tag", Byte::class))
        when (ref.target) {
            is TypeRefTarget.Layout -> add(Frame("Layout ID", idFields()))
            is TypeRefTarget.History -> add(scalar("Type history", UUID::class))
            is TypeRefTarget.Parameter -> add(scalar("Parameter index", Int::class))
            TypeRefTarget.Star -> Unit
        }
        add(scalar("Nullable", Boolean::class))
        add(scalar("Has kind", Boolean::class))
        ref.kind?.name?.let { kind ->
            add(Frame(kind, stringFields(kind.encodeToByteArray().size)))
        }
        add(argumentList("Nested arguments", ref.arguments))
    }))
})

internal fun stringFields(size: Int) = listOf(scalar("Length $size", Int::class), bytes("UTF-8 data", "Byte × $size", size))

internal fun bytes(label: String, type: String, size: Int) = Cell(label, type, "$size bytes", size, "#efe1cd")

internal fun PayloadEncoding.Codec.payloadCell(factory: CodecFactory<*>, size: Int? = null): Cell {
    val codec = if (factory.usesSimpleCodec()) "SimpleCodec" else "Custom codec"
    return Cell(formatId, "$codec v$formatVersion", size?.let { "$it bytes" } ?: "size unknown", size,
        "#e1e4e8", "$codec defines the encoding. Its internal byte layout is opaque to the schema.")
}

private fun CodecFactory<*>.usesSimpleCodec(): Boolean = when (this) {
    is SimpleCodecAdapterFactory -> true
    is OverrideCodecFactory -> encoder == null && decoder == null && delegateCodecFactory.usesSimpleCodec()
    else -> false
}
