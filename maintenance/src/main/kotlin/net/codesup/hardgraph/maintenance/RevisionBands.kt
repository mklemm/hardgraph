/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.maintenance

import net.codesup.hardgraph.maintenance.Band.Frame
import net.codesup.hardgraph.core.DataSource
import net.codesup.hardgraph.core.buffer.ByteBufferDataSource
import net.codesup.hardgraph.core.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.core.meta.*
import net.codesup.hardgraph.core.meta.persistent.*
import net.codesup.hardgraph.core.store.StoredObject
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.store.getVersionId
import java.net.URI
import java.nio.ByteBuffer
import java.util.UUID

/** Measures one bounded payload in wire order without following references or displaying user values. */
internal class RevisionBands(
    private val resolve: (TypeRef<*>) -> DiagramLayout?,
    bytes: ByteArray,
    private val referenceLink: ((UUID, UUID?) -> URI)?,
    private val codecs: Map<PayloadEncoding.Codec, DataSource.(List<StoredTypeRef>) -> Any>,
) {
    private val buffer = ByteBuffer.wrap(bytes)
    private val source = ByteBufferDataSource(buffer)

    fun read(layout: DiagramLayout, args: List<StoredTypeRef>): List<Band> =
        body(layout, args.map { it.toTypeRef<Any>() }, root = true).also {
            require(!buffer.hasRemaining()) { "${buffer.remaining()} trailing payload bytes for ${layout.id}" }
        }

    private fun body(layout: DiagramLayout, args: List<TypeRef<*>>, root: Boolean = false): List<Band> =
        when (val encoding = layout.payloadEncoding) {
            PayloadEncoding.OrderedProperties -> layout.fields().map {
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
        val layout = if (kind == TypeKind.Primitive) null else resolve(ref)
        val polymorphic = layout?.inlineTypeTag == InlineTypeTag.RuntimeLayoutVersionId
        val edge = when (kind) {
            TypeKind.Primitive -> "Primitive"
            TypeKind.ReferenceType -> "Hard reference"
            TypeKind.SoftReferenceType -> "Soft reference"
            TypeKind.ValueType -> if (polymorphic) "Polymorphic inline" else "Final inline"
        }
        var href: URI? = null
        val members = buildList {
            if (ref.isNullable) {
                val present = source.getBoolean()
                add(scalar(if (present) "Present" else "Null", Boolean::class))
                if (!present) return@buildList
            }
            when (kind) {
                TypeKind.Primitive -> add(primitive(ref))
                TypeKind.ReferenceType -> {
                    val target = source.getVersionId()
                    href = referenceLink?.invoke(target.objectId, target.revisionId)
                    addAll(idFields())
                }
                TypeKind.SoftReferenceType -> {
                    val history = source.getUuid()
                    href = referenceLink?.invoke(history, null)
                    add(scalar("objectId", UUID::class))
                }
                TypeKind.ValueType -> {
                    val declared = requireNotNull(layout)
                    val id = if (polymorphic) {
                        add(Frame("Runtime layout ID", idFields()))
                        source.getVersionId()
                    } else declared.id
                    val actual = if (id == declared.id) declared else requireNotNull(resolve(TypeRef<Any>(id, false, kind)))
                    val args = if (id == declared.id) ref.arguments else {
                        val stored = source.getStoredTypeRefs()
                        add(argumentList("Runtime type arguments", stored))
                        stored.map { it.toTypeRef<Any>() }
                    }
                    add(Frame(actual.className, body(actual, args.ifEmpty { actual.fixedCollectionArguments })))
                }
            }
        }
        return Frame("$name · $edge" + layout?.simpleName?.let { " · $it" }.orEmpty(), members, edge = true, propertyName = if (property) name else null, href = href)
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

internal fun renderRevision(
    layout: DiagramLayout, resolve: (TypeRef<*>) -> DiagramLayout?, record: StoredObject, revision: VersionId?,
    scalarReaders: Map<PayloadEncoding.Codec, DataSource.(List<StoredTypeRef>) -> Any>, header: ByteArray?,
    referenceLink: ((UUID, UUID?) -> URI)? = null,
): String {
    val payload = RevisionBands(resolve, record.bytes, referenceLink, scalarReaders).read(layout, record.type.arguments)
    val fields = if (header == null) payload else listOf(
        recordHeader(record, header),
        Frame("Object payload · ${record.bytes.size} bytes", payload),
    )
    val total = Math.addExact(header?.size ?: 0, record.bytes.size)
    val measurement = (header?.let { "${it.size} header bytes + " }.orEmpty() + "${record.bytes.size} payload bytes" +
        (revision?.let { "   /   revision ${it.revisionId}" } ?: ""))
    return renderBands(layout.simpleName, layout.className, fields,
        measurement, total, if (header != null) "MVStore record" else "Object payload")
}

private fun recordHeader(record: StoredObject, header: ByteArray) = Frame("Record header · ${header.size} bytes", buildList {
    add(scalar("Format version ${header.first()}", Byte::class))
    add(scalar("Pinned ${record.pinned}", Boolean::class))
    add(scalar("Incoming references ${record.incomingReferences}", Long::class))
    add(scalar("Hard reference count ${record.hardReferences.size}", Int::class))
    record.hardReferences.indices.forEach { add(Frame("Hard reference ${it + 1}", idFields(), edge = true)) }
    add(Frame("Schema revision ID", idFields()))
    add(argumentList("Stored type arguments", record.type.arguments))
})
