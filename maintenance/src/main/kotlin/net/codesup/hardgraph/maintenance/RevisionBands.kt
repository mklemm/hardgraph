/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.maintenance

import net.codesup.hardgraph.maintenance.Band.Cell
import net.codesup.hardgraph.maintenance.Band.Frame
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.buffer.ByteBufferDataSource
import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.objectio.meta.*
import net.codesup.hardgraph.objectio.meta.persistent.*
import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.store.getVersionId
import java.nio.ByteBuffer
import java.util.UUID

/** Measures one bounded payload in wire order without following references or displaying user values. */
internal class RevisionBands(
    private val registry: ClassRegistry,
    bytes: ByteArray,
    private val codecs: Map<PayloadEncoding.Codec, DataSource.(List<StoredTypeRef>) -> Any>,
) {
    private val buffer = ByteBuffer.wrap(bytes)
    private val source = ByteBufferDataSource(buffer)

    fun read(layout: ClassLayout<*>, args: List<StoredTypeRef>): List<Band> =
        body(layout, args.map { it.toTypeRef<Any>() }, root = true).also {
            require(!buffer.hasRemaining()) { "${buffer.remaining()} trailing payload bytes for ${layout.id}" }
        }

    private fun body(layout: ClassLayout<*>, args: List<TypeRef<*>>, root: Boolean = false): List<Band> =
        when (val encoding = layout.payloadEncoding) {
            PayloadEncoding.OrderedProperties -> registry.fieldsInWireOrder(layout).map {
                slot(it.name, it.type.toTypeRef<Any>().bind(args), property = true)
            }
            is PayloadEncoding.DescribedCodec -> listOf(content(encoding.root, args))
            is PayloadEncoding.Content -> listOf(content(encoding.root, args))
            is PayloadEncoding.EnumByName -> listOf(string("Enum symbol"))
            is PayloadEncoding.Codec -> {
                val start = buffer.position()
                if (root) buffer.position(buffer.limit())
                else encoding.readScalar(source, args.map { it.toStoredTypeRef() }, codecs)
                listOf(encoding.payloadCell(layout.codecFactory, buffer.position() - start))
            }
        }

    private fun content(node: Content<StoredTypeRef>, args: List<TypeRef<*>>): Band = when (node) {
        is Content.Slot -> slot("Item", node.type.toTypeRef<Any>().bind(args))
        is Content.Group -> Frame("Group", node.members.map { content(it, args) })
        is Content.Repeat -> {
            val count = source.getInt()
            require(count >= 0) { "Negative repeat count $count" }
            Frame("Sequence · $count ${if (count == 1) "item" else "items"}", buildList {
                add(scalar("Count $count", Int::class))
                repeat(count) { add(content(node.item, args)) }
            })
        }
    }

    private fun slot(name: String, ref: TypeRef<*>, property: Boolean = false): Band {
        val kind = requireNotNull(ref.typeKind) { "Unbound payload type ${ref.target}" }
        val layout = if (kind == TypeKind.Primitive) null else registry.layoutFor(ref)
        val polymorphic = layout?.inlineTypeTag == InlineTypeTag.RuntimeLayoutVersionId
        val edge = when (kind) {
            TypeKind.Primitive -> "Primitive"
            TypeKind.ReferenceType -> "Hard reference"
            TypeKind.SoftReferenceType -> "Soft reference"
            TypeKind.ValueType -> if (polymorphic) "Polymorphic inline" else "Final inline"
        }
        val members = buildList {
            if (ref.isNullable) {
                val present = source.getBoolean()
                add(scalar(if (present) "Present" else "Null", Boolean::class))
                if (!present) return@buildList
            }
            when (kind) {
                TypeKind.Primitive -> add(primitive(ref))
                TypeKind.ReferenceType -> { source.getVersionId(); addAll(idFields()) }
                TypeKind.SoftReferenceType -> { source.getUuid(); add(scalar("objectId", UUID::class)) }
                TypeKind.ValueType -> {
                    val declared = requireNotNull(layout)
                    val id = if (polymorphic) {
                        add(Frame("Runtime layout ID", idFields()))
                        source.getVersionId()
                    } else declared.id
                    val actual = if (id == declared.id) declared else registry.layoutFor(TypeRef<Any>(id, false, kind))
                    val args = if (id == declared.id) ref.arguments else {
                        val stored = source.getStoredTypeRefs()
                        add(argumentList("Runtime type arguments", stored))
                        stored.map { it.toTypeRef<Any>() }
                    }
                    add(Frame(actual.kClass.java.name, body(actual, args.ifEmpty { actual.fixedCollectionArguments })))
                }
            }
        }
        return Frame("$name · $edge" + layout?.kClass?.simpleName?.let { " · $it" }.orEmpty(), members, edge = true, propertyName = if (property) name else null)
    }

    private fun primitive(ref: TypeRef<*>): Band {
        val codec = PrimitiveCodecs.codecFor(ref)
        if (codec.type == String::class) return string("String")
        codec.reader(source)
        return if (codec.type == VersionId::class) Frame("VersionId", idFields()) else scalar("Value", codec.type)
    }

    private fun string(name: String): Band {
        val size = source.getInt()
        require(size in 0..buffer.remaining()) { "Invalid UTF-8 byte length $size" }
        buffer.position(buffer.position() + size)
        return Frame(name, stringFields(size))
    }
}
