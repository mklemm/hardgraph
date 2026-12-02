/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */
package net.codesup.hardgraph.web

import kotlinx.html.*
import kotlinx.html.stream.createHTML
import jakarta.json.*
import jakarta.json.bind.JsonbBuilder
import jakarta.ws.rs.NotAcceptableException
import jakarta.ws.rs.core.*
import java.io.StringWriter
import java.net.URI
import javax.xml.stream.XMLOutputFactory
import javax.xml.stream.XMLStreamWriter

/** Encodes a resource tree once, preserving the distinction between links and ordinary text. */
internal class Representation(request: Request) {
    private val variant = request.selectVariant(variants) ?: throw NotAcceptableException()

    val isHtml get() = variant.mediaType == MediaType.TEXT_HTML_TYPE

    fun htmlResponse(page: String): Response {
        check(isHtml)
        return respond(page, null)
    }

    fun objectPage(tree: Any, svg: String, toggle: URI?, includesHeader: Boolean): Response {
        val fields = StringWriter()
        XMLOutputFactory.newFactory().createXMLStreamWriter(fields).apply {
            node(tree, html = true)
            close()
        }
        val page = createHTML(xhtmlCompatible = true).html {
            lang = "en"
            head {
                title { +"Stored object revision" }
                meta { charset = "utf-8" }
                meta(name = "viewport", content = "width=device-width, initial-scale=1")
            }
            body {
                h1 { +"Stored object revision" }
                toggle?.let { p { a(href = it.toASCIIString()) {
                    +(if (includesHeader) "Hide binary record header" else "Show binary record header")
                } } }
                div {
                    style = "overflow-x:auto"
                    attributes["role"] = "region"
                    attributes["aria-label"] = "Stored revision diagram"
                    attributes["tabindex"] = "0"
                    unsafe { +svg } // Serialized and escaped by the SVG renderer.
                }
                h2 { +"Properties and links" }
                unsafe { +fields.toString() } // XMLStreamWriter escaped the property values and links.
            }
        }
        return htmlResponse("<!DOCTYPE html>\n$page")
    }

    fun response(tree: Any?, created: URI? = null): Response {
        val body = when (variant.mediaType) {
            MediaType.APPLICATION_JSON_TYPE -> json(tree).toString()
            else -> markup(tree, variant.mediaType == MediaType.TEXT_HTML_TYPE)
        }
        return respond(body, created)
    }

    private fun respond(body: String, created: URI?): Response {
        val builder = created?.let(Response::created) ?: Response.ok()
        return builder.entity(body).variant(variant).header("Vary", "Accept").build()
    }

    private fun json(value: Any?): JsonValue = when (value) {
        null -> JsonValue.NULL
        is URI -> Json.createObjectBuilder().add("href", value.toASCIIString()).build()
        is Map<*, *> -> Json.createObjectBuilder().apply { value.forEach { (k, v) -> add(k.toString(), json(v)) } }.build()
        is Iterable<*> -> Json.createArrayBuilder().apply { value.forEach { add(json(it)) } }.build()
        else -> scalar(value)
    }

    private fun markup(tree: Any?, html: Boolean): String {
        val out = StringWriter()
        val writer = XMLOutputFactory.newFactory().createXMLStreamWriter(out)
        with(writer) {
            if (html) {
                writeStartElement("html")
                writeStartElement("head")
                element("title", "Hardgraph")
                writeEndElement()
                writeStartElement("body")
            } else writeStartElement("resource")
            node(tree, html)
            writeEndElement()
            if (html) writeEndElement()
            close()
        }
        return out.toString()
    }

    private fun XMLStreamWriter.element(name: String, text: String) {
        writeStartElement(name)
        writeCharacters(text)
        writeEndElement()
    }

    private fun XMLStreamWriter.node(value: Any?, html: Boolean) {
        when (value) {
            is URI -> {
                writeStartElement(if (html) "a" else "link")
                writeAttribute("href", value.toASCIIString())
                writeCharacters(value.toASCIIString())
                writeEndElement()
            }
            is Map<*, *> -> {
                writeStartElement(if (html) "dl" else "object")
                for ((name, item) in value) {
                    if (html) element("dt", name.toString())
                    writeStartElement(if (html) "dd" else "field")
                    if (!html) writeAttribute("name", name.toString())
                    node(item, html)
                    writeEndElement()
                }
                writeEndElement()
            }
            is Iterable<*> -> {
                writeStartElement(if (html) "ol" else "array")
                for (item in value) {
                    writeStartElement(if (html) "li" else "item")
                    node(item, html)
                    writeEndElement()
                }
                writeEndElement()
            }
            else -> {
                val json = json(value)
                element(if (html) "span" else json.valueType.name.lowercase(),
                    (json as? JsonString)?.string ?: json.toString())
            }
        }
    }

    companion object {
        private val variants = Variant.mediaTypes(MediaType.APPLICATION_JSON_TYPE, MediaType.APPLICATION_XML_TYPE,
            MediaType.TEXT_HTML_TYPE).build()
        internal val binding = JsonbBuilder.create()
        private fun scalar(value: Any): JsonValue = when (value) {
            is Char, is java.util.UUID, is Enum<*>, is ULong -> Json.createValue(value.toString())
            is UByte -> Json.createValue(value.toInt())
            is UShort -> Json.createValue(value.toInt())
            is UInt -> Json.createValue(value.toLong())
            else -> Json.createReader(binding.toJson(value).reader()).use { it.readValue() }
        }
    }
}
