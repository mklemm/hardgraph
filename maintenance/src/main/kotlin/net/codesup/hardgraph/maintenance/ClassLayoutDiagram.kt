/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.maintenance

import kotlinx.css.*
import kotlinx.html.*
import kotlinx.html.stream.createHTML
import net.codesup.hardgraph.maintenance.Band.Cell
import net.codesup.hardgraph.maintenance.Band.Frame
import net.codesup.hardgraph.core.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.core.meta.*
import net.codesup.hardgraph.core.meta.persistent.*
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.store.ByteStoreSession
import net.codesup.hardgraph.core.store.StoredObject
import net.codesup.hardgraph.core.DataSource
import net.codesup.hardgraph.mvstore.mvRecordHeader
import java.util.UUID

/**
 * Renders the object payload for an exact [ClassLayout] as a self-contained SVG. The registry
 * resolves referenced layouts and inherited fields. Optional type arguments to [render] bind generic roots.
 * Record envelopes and out-of-line reference targets are outside the payload.
 */
class ClassLayoutDiagram(
    private val registry: ClassRegistry,
    private val scalarReaders: Map<PayloadEncoding.Codec, DataSource.(List<StoredTypeRef>) -> Any> = emptyMap(),
) {
    fun render(layout: ClassLayout<*>, arguments: List<TypeRef<*>> = emptyList()): String {
        return renderLayout(layout, arguments) { _, _ -> }
    }

    /**
     * Renders one independently scrollable band per reachable record layout, breadth first.
     * The root is depth zero. Hard and soft references each count as one hop, including
     * references inside inline values. Each exact revision and argument binding appears once.
     */
    fun renderHtml(layout: ClassLayout<*>, maxDepth: Int, arguments: List<TypeRef<*>> = emptyList()): String {
        require(maxDepth >= 0) { "maxDepth must be nonnegative" }
        data class Entry(val layout: ClassLayout<*>, val args: List<TypeRef<*>>, val depth: Int)
        val queue = ArrayDeque<Entry>()
        val seen = mutableSetOf<Pair<VersionId, List<TypeRef<*>>>>()
        fun enqueue(target: ClassLayout<*>, args: List<TypeRef<*>>, depth: Int) {
            val binding = args.ifEmpty { target.fixedCollectionArguments }
            if (seen.add(target.id to binding)) queue.addLast(Entry(target, binding, depth))
        }
        enqueue(layout, arguments, 0)
        return "<!DOCTYPE html>\n" + createHTML(xhtmlCompatible = true).html {
            lang = "en"
            head {
                meta { charset = "utf-8" }
                meta(name = "viewport", content = "width=device-width, initial-scale=1")
                title { +"${layout.kClass.java.name} · Class layouts" }
                style { unsafe { +diagramStyles } }
            }
            body {
                aside("diagram-legend") {
                    attributes["aria-label"] = "Class layout legend"
                    p { +"Object payload · $pixelsPerByte SVG units per byte. Blue frames mark nodes or structures. Amber frames mark property or content edges." }
                    p { +"Repeats show one item. Nullable values are shown present. Hover over an info icon for the full header." }
                    p { +"¹ Polymorphic values show the declared layout. Other layouts carry type arguments and their own payload." }
                }
                while (queue.isNotEmpty()) {
                    val entry = queue.removeFirst()
                    val svg = renderLayout(entry.layout, entry.args) { target, args ->
                        if (entry.depth < maxDepth) enqueue(target, args, entry.depth + 1)
                    }
                    div("layout") {
                        attributes["role"] = "region"
                        attributes["aria-label"] = entry.layout.kClass.java.name
                        attributes["tabindex"] = "0"
                        attributes["data-depth"] = entry.depth.toString()
                        // Batik serializes the diagram, including all schema labels, as escaped XML.
                        unsafe { +svg }
                    }
                }
            }
        }
    }

    private fun renderLayout(layout: ClassLayout<*>, arguments: List<TypeRef<*>>, onReference: ReferenceVisitor): String {
        val name = layout.kClass.simpleName ?: layout.kClass.java.name
        val args = arguments.ifEmpty { layout.fixedCollectionArguments }
        val root = TypeRef<Any>(layout.id, false, layout.kind, args)
        val body = body(layout, args, listOf(root), onReference)
        return renderBands(name, layout.kClass.java.name, body)
    }

    /** Reads an exact revision, optionally prefixing its payload with the MVStore map value header. */
    @JvmOverloads
    fun render(revision: VersionId, session: ByteStoreSession, includeHeader: Boolean = false): String =
        renderRecord(session.load(revision), revision, includeHeader)

    /** Measures a loaded record. Set [includeHeader] to show its MVStore representation. */
    @JvmOverloads
    fun render(record: StoredObject, includeHeader: Boolean = false): String = renderRecord(record, null, includeHeader)

    private fun renderRecord(record: StoredObject, revision: VersionId?, includeHeader: Boolean): String {
        val layout = registry.layoutFor(TypeRef<Any>(record.type.typeId, false, TypeKind.ValueType))
        val payload = RevisionBands(registry, record.bytes, scalarReaders).read(layout, record.type.arguments)
        val header = if (includeHeader) record.mvRecordHeader() else null
        val fields = if (header == null) payload else listOf(
            recordHeader(record, header),
            Frame("Object payload · ${record.bytes.size} bytes", payload),
        )
        val total = Math.addExact(header?.size ?: 0, record.bytes.size)
        val measurement = (header?.let { "${it.size} header bytes + " }.orEmpty() + "${record.bytes.size} payload bytes" +
            (revision?.let { "   /   revision ${it.revisionId}" } ?: ""))
        return renderBands(layout.kClass.simpleName ?: layout.kClass.java.name, layout.kClass.java.name, fields,
            measurement, total, if (includeHeader) "MVStore record" else "Object payload")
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

    private fun body(layout: ClassLayout<*>, args: List<TypeRef<*>>, path: List<TypeRef<*>>, onReference: ReferenceVisitor): List<Band> =
        when (val encoding = layout.payloadEncoding) {
            PayloadEncoding.OrderedProperties -> registry.fieldsInWireOrder(layout).map {
                slot(it.name, it.type.toTypeRef<Any>().bind(args), path, onReference, property = true)
            }
            is PayloadEncoding.DescribedCodec -> listOf(content(encoding.root, args, path, onReference))
            is PayloadEncoding.Content -> listOf(content(encoding.root, args, path, onReference))
            is PayloadEncoding.EnumByName -> listOf(stringBand("Enum symbol · String"))
            is PayloadEncoding.Codec -> listOf(encoding.payloadCell(layout.codecFactory))
        }

    private fun content(node: Content<StoredTypeRef>, args: List<TypeRef<*>>, path: List<TypeRef<*>>, onReference: ReferenceVisitor): Band = when (node) {
        is Content.Slot -> slot("Item", node.type.toTypeRef<Any>().bind(args), path, onReference)
        is Content.Group -> Frame("Group", node.members.map { content(it, args, path, onReference) })
        is Content.Repeat -> Frame("Sequence", listOf(
            scalar("Count n", Int::class), repeatedItem(content(node.item, args, path, onReference), node.item is Content.Slot),
        ))
    }

    private fun repeatedItem(item: Band, isSlot: Boolean = false): Frame {
        if (!item.isSingleByte()) return Frame("Repeat n times", listOf(item))
        // The repeat header takes the slot header's place. Keep any nested type frames.
        val children = if (isSlot && item is Frame) item.members else listOf(item)
        return Frame("Repeated one-byte item", children, edge = isSlot)
    }

    private fun Band.isSingleByte(): Boolean = when (this) {
        is Cell -> bytes == 1
        is Frame -> members.singleOrNull()?.isSingleByte() == true
    }

    private fun slot(name: String, ref: TypeRef<*>, path: List<TypeRef<*>>, onReference: ReferenceVisitor, property: Boolean = false): Band {
        val parameter = ref.target as? TypeRefTarget.Parameter
        val dynamic = parameter != null || ref.target == TypeRefTarget.Star
        val layout = if (!dynamic && ref.typeKind != TypeKind.Primitive) registry.layoutFor(ref) else null
        val edge = when (ref.typeKind) {
            TypeKind.ReferenceType -> "Hard reference"
            TypeKind.SoftReferenceType -> "Soft reference"
            TypeKind.Primitive -> "Primitive"
            TypeKind.ValueType -> when (layout?.inlineTypeTag) {
                InlineTypeTag.RuntimeLayoutVersionId -> "Polymorphic inline"
                InlineTypeTag.None -> "Final inline"
                null -> "Inline · runtime binding"
            }
            null -> "Runtime binding"
        }
        if (layout != null && (ref.typeKind == TypeKind.ReferenceType || ref.typeKind == TypeKind.SoftReferenceType))
            onReference(layout, ref.arguments)
        val value = when {
            ref.typeKind == TypeKind.ReferenceType -> idFields()
            ref.typeKind == TypeKind.SoftReferenceType -> listOf(scalar("objectId", UUID::class))
            parameter != null -> listOf(unknown("Value", "Parameter ${parameter.index}"))
            dynamic -> listOf(unknown("Value", "Star projection"))
            ref.typeKind == TypeKind.Primitive -> when (val type = requireNotNull(PrimitiveCodecs.classFor(ref.typeId))) {
                String::class -> listOf(stringBand("String"))
                VersionId::class -> listOf(Frame("VersionId", idFields()))
                else -> listOf(scalar("Value", type))
            }
            else -> {
                requireNotNull(layout)
                // Nested uses such as List<List<Int>> consume a supplied argument. A
                // recursive declaration revisits its layout without consuming one.
                val ancestor = path.lastOrNull { it.target == ref.target }
                val fields = if (ancestor != null && !ancestor.containsArgument(ref))
                    listOf(unknown("Value", "Recursive payload"))
                    else body(layout, ref.arguments.ifEmpty { layout.fixedCollectionArguments }, path + ref, onReference)
                if (layout.inlineTypeTag == InlineTypeTag.RuntimeLayoutVersionId)
                    listOf(Frame("Runtime layout ID", idFields()), Frame("Declared case¹", fields))
                else listOf(Frame(layout.kClass.simpleName ?: layout.kClass.java.name, fields))
            }
        }
        val members = if (ref.isNullable && ref.target != TypeRefTarget.Star)
            listOf(scalar("Present?", Boolean::class), Frame("If present", value))
        else value
        val targetName = layout?.kClass?.simpleName?.let { " · $it" }.orEmpty()
        return Frame("$name · $edge$targetName", members, edge = true, propertyName = if (property) name else null)
    }

    private fun TypeRef<*>.containsArgument(ref: TypeRef<*>): Boolean = arguments.any {
        (it.target == ref.target && it.arguments == ref.arguments) || it.containsArgument(ref)
    }

    private fun stringBand(name: String) = Frame("$name · 4 + n bytes", listOf(
        scalar("Length n", Int::class), repeatedItem(scalar("UTF-8 byte", Byte::class)),
    ))

    private fun unknown(name: String, description: String) = Cell(name, description, "size unknown", null, CellPaint.Opaque)
}

private typealias ReferenceVisitor = (ClassLayout<*>, List<TypeRef<*>>) -> Unit

private val diagramStyles = CssBuilder().apply {
    rule("body") {
        margin = Margin(0.px)
    }
    rule(".diagram-legend") {
        padding = Padding(0.px, 24.px)
        fontFamily = "sans-serif"
    }
    rule(".layout") {
        width = 100.pct
        overflowX = Overflow.auto
        borderBottom = Border(1.px, BorderStyle.solid, Color("#cbd6dc"))
    }
    rule(".layout svg") {
        display = Display.block
        maxWidth = LinearDimension.none
    }
}.toString()
