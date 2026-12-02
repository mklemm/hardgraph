/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.maintenance

import net.codesup.hardgraph.core.codecs.CodecFactory
import net.codesup.hardgraph.core.codecs.OverrideCodecFactory
import net.codesup.hardgraph.core.codecs.SimpleCodecAdapterFactory
import net.codesup.hardgraph.core.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.core.meta.persistent.StoredTypeRef
import net.codesup.hardgraph.maintenance.Band.Frame
import net.codesup.hardgraph.maintenance.Band.Cell
import net.codesup.hardgraph.core.meta.TypeRef
import net.codesup.hardgraph.core.meta.TypeRefTarget
import java.util.UUID
import kotlin.reflect.KClass

internal sealed interface Band {
    val label: String
    data class Cell(override val label: String, val type: String, val size: String, val bytes: Int?, val paint: CellPaint, val note: String? = null) : Band
    data class Frame(override val label: String, val members: List<Band>, val edge: Boolean = false, val propertyName: String? = null,
                     val href: java.net.URI? = null) : Band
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
    val (bytes, paint) = when (type) {
        Boolean::class -> 1 to CellPaint.Boolean
        Byte::class -> 1 to CellPaint.Byte
        UByte::class -> 1 to CellPaint.UByte
        Char::class -> 2 to CellPaint.Char
        Short::class -> 2 to CellPaint.Short
        UShort::class -> 2 to CellPaint.UShort
        Int::class -> 4 to CellPaint.Int
        UInt::class -> 4 to CellPaint.UInt
        Float::class -> 4 to CellPaint.Float
        Long::class -> 8 to CellPaint.Long
        ULong::class -> 8 to CellPaint.ULong
        Double::class -> 8 to CellPaint.Double
        UUID::class -> 16 to CellPaint.UUID
        else -> error("Missing diagram size for primitive $type")
    }
    return Cell(label, requireNotNull(type.simpleName), "$bytes ${if (bytes == 1) "byte" else "bytes"}", bytes, paint)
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

internal fun bytes(label: String, type: String, size: Int) = Cell(label, type, "$size bytes", size, CellPaint.Byte)

internal fun PayloadEncoding.Codec.payloadCell(factory: CodecFactory<*>?, size: Int? = null): Cell {
    val codec = if (factory?.usesSimpleCodec() == true) "SimpleCodec" else "Custom codec"
    return Cell(formatId, "$codec v$formatVersion", size?.let { "$it bytes" } ?: "size unknown", size,
        CellPaint.Opaque, "$codec defines the encoding. Its internal byte layout is opaque to the schema.")
}

private fun CodecFactory<*>.usesSimpleCodec(): Boolean = when (this) {
    is SimpleCodecAdapterFactory -> true
    is OverrideCodecFactory -> encoder == null && decoder == null && delegateCodecFactory.usesSimpleCodec()
    else -> false
}
