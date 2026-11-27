/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.maintenance

import net.codesup.hardgraph.maintenance.Band.Cell
import net.codesup.hardgraph.maintenance.Band.Frame
import org.apache.batik.dom.GenericDOMImplementation
import org.w3c.dom.Element
import java.awt.Font
import java.awt.font.FontRenderContext
import java.awt.geom.AffineTransform
import java.io.StringWriter
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import kotlin.math.ceil

private const val nodeColor = "#376281"
private const val edgeColor = "#ac551d"
private const val ink = "#142f40"
private const val namespace = "http://www.w3.org/2000/svg"
private const val pixelsPerByte = 16
private val fontMetrics = FontRenderContext(AffineTransform(), true, true)

private fun textWidth(text: String, size: Int, bold: Boolean = false): Int =
    ceil(Font("SansSerif", if (bold) Font.BOLD else Font.PLAIN, size).getStringBounds(text, fontMetrics).width).toInt()

private fun Element.add(tag: String, vararg attributes: Pair<String, Any>): Element =
    ownerDocument.createElementNS(namespace, tag).also { element ->
        attributes.forEach { (name, value) -> element.setAttribute(name, value.toString()) }
        appendChild(element)
    }

private fun Element.text(x: Int, y: Int, value: String, size: Int, color: String = ink, bold: Boolean = false): Element =
    add("text", "x" to x, "y" to y, "font-size" to size, "fill" to color,
        "font-weight" to if (bold) "bold" else "normal").also { it.textContent = value }

private const val headerHeight = 20

private data class Box(val band: Band, val width: Int, val children: List<Box> = emptyList())

private fun measure(band: Band): Box = when (band) {
    is Cell -> Box(band, Math.multiplyExact(band.bytes ?: 0, pixelsPerByte))
    is Frame -> {
        val children = band.members.map(::measure).filter { it.width > 0 }
        Box(band, Math.toIntExact(children.sumOf { it.width.toLong() }), children)
    }
}

private fun Cell.rotatesAt(width: Int): Boolean =
    maxOf(textWidth(label, 12), textWidth(type, 14, true), textWidth(size, 12)) + 8 > width

private fun Cell.singleLine() = "$label · $type · $size"

// Frames at the same depth share a header track. All primitives share the bottom strip.
private class Tracks(boxes: List<Box>) {
    private var headerLevels = 0
    var cellHeight = 62
        private set

    init {
        boxes.forEach { visit(it, 0) }
    }

    private fun visit(box: Box, level: Int) {
        when (val band = box.band) {
            is Cell -> if (band.rotatesAt(box.width))
                cellHeight = maxOf(cellHeight, textWidth(band.singleLine(), 12) + 16)
            is Frame -> {
                headerLevels = maxOf(headerLevels, level + 1)
                box.children.forEach { visit(it, level + 1) }
            }
        }
    }

    val cellTop = headerLevels * headerHeight
    val height = cellTop + cellHeight
}

private fun Element.drawHeader(frame: Frame, width: Int, color: String) {
    val short = frame.propertyName ?: frame.label.substringBefore(" · ")
    val heading = listOf(frame.label, short).firstOrNull { textWidth(it, 11, true) + 4 <= width }
    if (heading != null) {
        text(2, 14, heading, 11, color, true)
        return
    }
    // A native SVG tooltip also works in the horizontally scrollable HTML view.
    val icon = add("g", "class" to "header-info", "cursor" to "help")
    icon.add("title").textContent = frame.label
    icon.add("rect", "width" to width, "height" to headerHeight, "fill" to "transparent")
    icon.add("circle", "cx" to width / 2, "cy" to 10, "r" to 6, "fill" to color)
    icon.text(width / 2, 14, "i", 11, "#ffffff", true).setAttribute("text-anchor", "middle")
}

private fun Element.draw(box: Box, x: Int, top: Int, level: Int, tracks: Tracks) {
    val band = box.band
    val y = if (band is Cell) tracks.cellTop else level * headerHeight
    val group = add("g", "transform" to "translate($x,${top + y})")
    when (band) {
        is Cell -> {
            group.add("rect", "width" to box.width, "height" to tracks.cellHeight, "fill" to band.color,
                "stroke" to "#ffffff", "data-bytes" to requireNotNull(band.bytes))
            if (band.rotatesAt(box.width)) {
                group.text(0, 0, band.singleLine(), 12)
                    .setAttribute("transform", "translate(${box.width / 2 - 4},8) rotate(90)")
            } else {
                group.text(5, 16, band.label, 12)
                group.text(5, 36, band.type, 14, bold = true)
                group.text(5, 53, band.size, 12)
            }
        }
        is Frame -> {
            group.setAttribute("aria-label", band.label)
            group.add("title").textContent = band.label
            val color = if (band.edge) edgeColor else nodeColor
            val height = tracks.height - y
            group.add("rect", "width" to box.width, "height" to height,
                "fill" to if (band.edge) "#fff6e9" else "#eef4f7")
            group.drawHeader(band, box.width, color)
            var offset = 0
            for (child in box.children) {
                group.draw(child, offset, -y, level + 1, tracks)
                offset += child.width
            }
            group.add("rect", "width" to box.width, "height" to height, "fill" to "none", "stroke" to color)

        }
    }
}

private fun Band.diagramNotes(path: String): List<String> = when (this) {
    is Cell -> when {
        note != null -> listOf("$path · $label ($type, $size). $note")
        bytes == null -> listOf("$path · $label · $type ($size)")
        else -> emptyList()
    }
    is Frame -> if (members.isEmpty()) listOf("$path · $label (empty, 0 bytes)")
        else members.flatMap { it.diagramNotes("$path · $label") }
}

internal fun renderBands(name: String, qualifiedName: String, fields: List<Band>, measurement: String? = null, expectedBytes: Int? = null, subject: String = "Object payload"): String {
    val boxes = fields.map(::measure).filter { it.width > 0 }
    if (expectedBytes != null) check(boxes.sumOf { it.width.toLong() } == expectedBytes.toLong() * pixelsPerByte) {
        "Rendered sections do not cover the stored bytes"
    }
    val notes = fields.flatMap { it.diagramNotes(name) }
    val width = maxOf(930, textWidth(qualifiedName, 14) + 48,
        boxes.sumOf { it.width } + 48,
        (notes.maxOfOrNull { textWidth(it, 13) } ?: 0) + 48)
    val doc = GenericDOMImplementation.getDOMImplementation().createDocument(namespace, "svg", null)
    val svg = doc.documentElement
    svg.setAttribute("font-family", "SansSerif, sans-serif")
    svg.add("title").textContent = "$qualifiedName · $subject"
    val background = svg.add("rect", "width" to width, "fill" to "#ffffff")
    svg.text(24, 40, name, 30, bold = true)
    svg.text(24, 63, qualifiedName, 14)
    svg.text(24, 94, "$subject   /   16 SVG units per byte", 16, bold = true)
    svg.text(24, 118, "Blue · node or structure", 14, nodeColor)
    svg.text(250, 118, "Amber · property or content edge", 14, edgeColor)
    if (measurement == null) {
        svg.text(24, 146, "Repeats show one item. Hover over an info icon for the full header. Nullable values are shown present.", 14)
        svg.text(24, 167, "¹ Polymorphic values show the declared layout. Other layouts carry type arguments and their own payload.", 14)
    } else svg.text(24, 146, measurement, 14)
    var y = if (measurement == null) 186 else 160
    if (expectedBytes != null && expectedBytes > 0) {
        val ruler = svg.add("g", "class" to "byte-offset-ruler", "transform" to "translate(24,$y)")
        ruler.add("title").textContent = "Byte offsets from the start of the displayed record or payload"
        for (offset in 0 until expectedBytes step 8) {
            val x = offset * pixelsPerByte
            ruler.text(x, 12, "+$offset B", 11)
            ruler.add("line", "x1" to x, "x2" to x, "y1" to 15, "y2" to 22, "stroke" to ink)
        }
        y += 22
    }
    if (boxes.isNotEmpty()) {
        var x = 24
        val top = y
        val tracks = Tracks(boxes)
        for (box in boxes) {
            svg.draw(box, x, top, 0, tracks)
            x += box.width
        }
        y = top + tracks.height + 18
    }
    for (note in notes) {
        svg.text(24, y + 15, note, 13)
        y += 22
    }
    if (fields.isEmpty()) svg.text(24, y + 15, "Empty payload · 0 bytes", 14)
    val height = y + 38
    svg.setAttribute("viewBox", "0 0 $width $height")
    svg.setAttribute("width", width.toString())
    svg.setAttribute("height", height.toString())
    background.setAttribute("height", height.toString())
    return StringWriter().also { writer ->
        TransformerFactory.newInstance().newTransformer().apply {
            setOutputProperty(OutputKeys.INDENT, "yes")
            setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes")
        }.transform(DOMSource(doc), StreamResult(writer))
    }.toString()
}
