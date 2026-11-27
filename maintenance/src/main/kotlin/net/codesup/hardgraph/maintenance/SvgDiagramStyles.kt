/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.maintenance

import kotlinx.css.CssBuilder
import kotlinx.css.Cursor
import kotlinx.css.FontWeight
import kotlinx.css.cursor
import kotlinx.css.fontFamily
import kotlinx.css.fontSize
import kotlinx.css.fontWeight
import kotlinx.css.px

// Scope every rule to diagram SVGs, including when several are embedded in an HTML page.
internal val svgDiagramStyles = CssBuilder().apply {
    val root = ".hardgraph-diagram"
    val ink = "#142f40"
    rule(root) { fontFamily = "SansSerif, sans-serif" }
    rule("$root text") {
        put("fill", ink)
        fontWeight = FontWeight.normal
    }
    for (size in listOf(11, 12, 13, 14, 16, 30)) {
        rule("$root .size-$size") { fontSize = size.px }
    }
    rule("$root .bold") { fontWeight = FontWeight.bold }
    rule("$root .background") { put("fill", "#ffffff") }
    rule("$root .header-info") { cursor = Cursor.help }
    rule("$root .hit-area") { put("fill-opacity", "0") }
    rule("$root .info-label") {
        put("fill", "#ffffff")
        put("text-anchor", "middle")
    }
    rule("$root .byte-offset-ruler line") { put("stroke", ink) }
    for ((kind, color) in listOf("node" to "#376281", "edge" to "#ac551d")) {
        rule("$root .$kind") { put("fill", color) }
        rule("$root .$kind-border") {
            put("fill", "none")
            put("stroke", color)
        }
    }
    rule("$root .node-panel") { put("fill", "#eef4f7") }
    rule("$root .edge-panel") { put("fill", "#fff6e9") }
    rule("$root [data-bytes]") { put("stroke", "#ffffff") }
    for (paint in CellPaint.entries) {
        rule("$root .${paint.cssClass}") { put("fill", paint.fill) }
    }
}.toString()
