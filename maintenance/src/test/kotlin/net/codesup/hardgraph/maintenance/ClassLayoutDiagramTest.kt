/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.maintenance

import net.codesup.hardgraph.core.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.core.meta.TypeKind
import net.codesup.hardgraph.core.meta.persistent.*
import net.codesup.hardgraph.core.store.StoredObject
import net.codesup.hardgraph.core.store.StoredType
import net.codesup.hardgraph.core.store.VersionId
import java.util.UUID
import net.codesup.hardgraph.core.meta.TypeRef
import net.codesup.hardgraph.mvstore.mvRecordHeader
import net.codesup.hardgraph.mvstore.MVStoreByteStore
import net.codesup.hardgraph.timebill.model.Day
import net.codesup.hardgraph.timebill.model.Timesheet
import net.codesup.hardgraph.timebill.timebillStore
import org.junit.jupiter.api.io.TempDir
import org.w3c.dom.Element
import java.nio.file.Path
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.*

/** Checks the diagram against the fixture's wire order and edge declarations. */
class ClassLayoutDiagramTest {
    @TempDir lateinit var directory: Path

    private fun parse(svg: String) = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        .newDocumentBuilder().parse(svg.byteInputStream())

    private fun labels(svg: String): List<String> {
        val elements = parse(svg).getElementsByTagName("*")
        return buildList {
            for (i in 0 until elements.length) {
                val element = elements.item(i) as Element
                if (element.hasAttribute("aria-label")) add(element.getAttribute("aria-label"))
                else if (element.localName == "text" && (element.parentNode as? Element)?.hasAttribute("aria-label") != true)
                    addAll(element.textContent.split(" · "))
            }
        }
    }

    @Test
    fun rendersEachPersistedRevisionWithoutItsDomainClass() {
        val id = VersionId(UUID.randomUUID())
        val field = StoredPropertyLayout("formerName",
            StoredTypeRef(requireNotNull(PrimitiveCodecs.idFor(Int::class)), false, TypeKind.Primitive))
        val old = StoredClassLayout(id, StoredClassLayoutStructure("retired.model.Invoice", listOf(field)), null)
        val head = StoredClassLayout(id.next(), old.layout.copy(propertyLayouts = listOf(field.copy(name = "currentName"))), old)
        val diagram = StoredLayoutDiagram(StoredSchema(listOf(head)))
        val historicalPage = diagram.renderHtml(old)
        assertContains(historicalPage, "retired.model.Invoice")
        assertContains(historicalPage, "formerName")
        assertFalse("currentName" in historicalPage)
        assertContains(diagram.renderHtml(head), "currentName")

        val record = StoredObject(StoredType(old.id), byteArrayOf(0, 0, 0, 15))
        val historicalRecord = diagram.renderRecord(VersionId(UUID.randomUUID()), record)
        assertContains(historicalRecord, "formerName")
        assertContains(historicalRecord, "4 payload bytes")
        assertFalse("currentName" in historicalRecord)
    }

    data class Price(val amount: java.math.BigDecimal, val time: java.time.LocalTime)

    @Test
    fun expandsDescribedScalarsAndIdentifiesOpaqueOnes() {
        MVStoreByteStore(directory.resolve("prices.mv")).use { bytes ->
            val store = bytes.timebillStore { referenceClass<Price>() }
            val diagram = ClassLayoutDiagram(store.classRegistry)
            val declared = diagram.render(store.classRegistry.layoutFor(Price::class))
            val id = store.session().use { session ->
                session.put(Price(java.math.BigDecimal("12.30"), java.time.LocalTime.NOON)).also { session.commit() }
            }
            bytes.session().use { raw ->
                val record = raw.load(id)
                val measured = diagram.render(record)
                for (svg in listOf(declared, measured)) {
                    val note = labels(svg).firstOrNull { it.contains("internal byte layout") }
                    assertNotNull(note)
                    assertContains(note, "SimpleCodec")
                    assertContains(svg, "java.time.LocalTime")
                    assertFalse(svg.contains("java.math.BigDecimal (SimpleCodec"))
                    assertContains(svg, "amount · Final inline · BigDecimal")
                }
                val groups = parse(declared).getElementsByTagNameNS("*", "g")
                val marker = (0 until groups.length).map { groups.item(it) as Element }
                    .first { it.getAttribute("aria-label") == "Repeated one-byte item" }
                assertEquals("16", (marker.getElementsByTagNameNS("*", "rect").item(0) as Element).getAttribute("width"))
                val icon = marker.getElementsByTagNameNS("*", "g").item(0) as Element
                assertEquals("header-info", icon.getAttribute("class"))
                assertEquals("Repeated one-byte item", icon.getElementsByTagNameNS("*", "title").item(0).textContent)
                assertFalse(marker.textContent.contains("Item"))
                assertFalse(measured.contains("Repeated one-byte item"))
                assertContains(declared, "size unknown")
                assertContains(measured, "Sequence · 2 items")
                assertContains(measured, "data-bytes=\"1\"")
            }
        }
    }

    data class Link(val next: Link?, val alternate: Link?)

    @Test
    fun htmlFollowsReferencesInWireOrderWithinTheDepthLimit() {
        MVStoreByteStore(directory.resolve("overview.mv")).use { bytes ->
            val registry = bytes.timebillStore {
                referenceClass<Link> { property(Link::alternate) { softReference() } }
            }.classRegistry
            val diagram = ClassLayoutDiagram(registry)
            val layout = registry.layoutFor(Timesheet::class)
            fun regions(html: String): List<Pair<String, Int>> {
                val document = parse(html)
                val legends = document.getElementsByTagName("aside")
                assertEquals(1, legends.length)
                for (text in listOf("Object payload", "16 SVG units per byte", "Blue", "Amber", "Repeats", "¹ Polymorphic")) {
                    assertContains(legends.item(0).textContent, text)
                }
                val divs = document.getElementsByTagName("div")
                return List(divs.length) { i ->
                    val region = divs.item(i) as Element
                    assertEquals(1, region.getElementsByTagNameNS("http://www.w3.org/2000/svg", "svg").length)
                    val svg = region.getElementsByTagNameNS("*", "svg").item(0) as Element
                    val headings = (0 until svg.childNodes.length).map { svg.childNodes.item(it) }
                        .takeWhile { it.localName != "g" }.filter { it.localName == "text" }.map { it.textContent }
                    val qualifiedName = region.getAttribute("aria-label")
                    assertEquals(listOf(qualifiedName.substringAfterLast('.').substringAfterLast('$'), qualifiedName), headings)
                    region.getAttribute("aria-label").substringAfterLast('.') to region.getAttribute("data-depth").toInt()
                }
            }
            val expected = listOf("Timesheet" to 0, "TimesheetBaseline" to 1, "Task" to 1, "TimesheetApproval" to 2)
            for (depth in 0..2) {
                assertEquals(expected.filter { it.second <= depth }, regions(diagram.renderHtml(layout, depth)))
            }
            assertEquals(listOf("ClassLayoutDiagramTest\$Link" to 0), regions(diagram.renderHtml(registry.layoutFor(Link::class), 100)))
            assertFailsWith<IllegalArgumentException> { diagram.renderHtml(layout, -1) }
        }
    }

    @Test
    fun rendersTimesheetInWireOrderWithInlineAndReferencedItems() {
        MVStoreByteStore(directory.resolve("timebill.mv")).use { bytes ->
            val registry = bytes.timebillStore().classRegistry
            val texts = labels(ClassLayoutDiagram(registry).render(registry.layoutFor(Timesheet::class)))
            val top = listOf("baselines", "days", "id", "monthInYear", "number", "projectId", "sourceId", "updateSequence", "version", "year")
            assertEquals(top, texts.map { it.substringBefore(" · ") }.filter { it in top })
            assertContains(texts, "days · Polymorphic inline · List")
            assertContains(texts, "Item · Final inline · Day")
            val edge = texts.indexOf("task · Hard reference · Task")
            assertTrue(edge >= 0)
            assertEquals(listOf("objectId", "UUID", "16 bytes", "revisionId", "UUID", "16 bytes"), texts.drop(edge + 1).take(6))
            assertContains(texts, "Count n")
            assertContains(texts, "UTF-8 byte")
            assertContains(texts, "String · 4 + n bytes")
            assertContains(texts, "updateSequence · Primitive")
        }
    }

    @Test
    fun declaredTimesheetFieldsFormOneContinuousBar() {
        MVStoreByteStore(directory.resolve("single-bar.mv")).use { bytes ->
            val registry = bytes.timebillStore().classRegistry
            val layout = registry.layoutFor(Timesheet::class)
            val svg = parse(ClassLayoutDiagram(registry).render(layout)).documentElement
            assertFalse(svg.textContent.contains("+0 B"))
            val fields = (0 until svg.childNodes.length).mapNotNull { svg.childNodes.item(it) as? Element }
                .filter { it.localName == "g" && it.hasAttribute("aria-label") }
            assertEquals(registry.fieldsInWireOrder(layout).map { it.name },
                fields.map { it.getAttribute("aria-label").substringBefore(" · ") })

            val positions = fields.map { field ->
                field.getAttribute("transform").removePrefix("translate(").removeSuffix(")").split(',').map(String::toInt)
            }
            assertEquals(1, positions.map { it[1] }.distinct().size)
            for (i in 0 until fields.lastIndex) {
                val frame = fields[i].getElementsByTagNameNS("*", "rect").item(0) as Element
                assertEquals(positions[i][0] + frame.getAttribute("width").toInt(), positions[i + 1][0])
            }
        }
    }

    @Test
    fun headersShowPropertyNamesOrAnIconWithTheFullTooltip() {
        val cell = scalar("Value", Byte::class)
        val narrow = Band.Frame("longFlagName · Primitive", listOf(cell), edge = true, propertyName = "longFlagName")
        val wide = Band.Frame("id · Primitive", idFields(), edge = true, propertyName = "id")
        val doc = parse(renderBands("Example", "Example", listOf(narrow, wide)))
        val groups = doc.getElementsByTagNameNS("*", "g")
        val icon = (0 until groups.length).map { groups.item(it) as Element }
            .single { it.getAttribute("class") == "header-info" }
        assertEquals(narrow.label, icon.getElementsByTagNameNS("*", "title").item(0).textContent)
        val texts = doc.getElementsByTagNameNS("*", "text")
        val labels = (0 until texts.length).map { texts.item(it) as Element }
        assertEquals("14", labels.single { it.textContent == wide.label }.getAttribute("y"))
        assertEquals("translate(4,8) rotate(90)", labels.single { it.textContent == "Value · Byte · 1 byte" }.getAttribute("transform"))
        assertFalse(labels.any { it.textContent == narrow.propertyName })
    }

    @Test
    fun primitiveAndReferenceWidthsShareOneByteScale() {
        MVStoreByteStore(directory.resolve("widths.mv")).use { bytes ->
            val registry = bytes.timebillStore().classRegistry
            val doc = parse(ClassLayoutDiagram(registry).render(registry.layoutFor(Timesheet::class)))
            val rectangles = doc.getElementsByTagNameNS("*", "rect")
            val cells = (0 until rectangles.length).map { rectangles.item(it) as Element }
                .filter { it.hasAttribute("data-bytes") }
            assertEquals(setOf(1, 4, 8, 16), cells.map { it.getAttribute("data-bytes").toInt() }.toSet())
            for (cell in cells) assertEquals(16 * cell.getAttribute("data-bytes").toInt(), cell.getAttribute("width").toInt())
            val frames = doc.getElementsByTagNameNS("*", "g")
            val hard = (0 until frames.length).map { frames.item(it) as Element }
                .single { it.getAttribute("aria-label") == "task · Hard reference · Task" }
            assertEquals("512", (hard.getElementsByTagNameNS("*", "rect").item(0) as Element).getAttribute("width"))
        }
    }

    data class Messages(val lines: List<String?>)

    @Test
    fun measuresExactReopenedRevisionIncludingUtf8NullsAndRuntimeArguments() {
        val file = directory.resolve("messages.mv")
        val id = MVStoreByteStore(file).use { bytes ->
            val store = bytes.timebillStore { referenceClass<Messages>() }
            store.session().use { session ->
                session.put(Messages(arrayListOf(null, "", "é界"))).also { session.commit() }
            }
        }
        MVStoreByteStore(file).use { bytes ->
            val store = bytes.timebillStore { referenceClass<Messages>() }
            val diagram = ClassLayoutDiagram(store.classRegistry)
            bytes.session().use { raw ->
                val record = raw.load(id)
                val svg = diagram.render(id, raw)
                val labels = labels(svg)
                assertContains(labels, "java.util.ArrayList")
                assertContains(labels, "Sequence · 3 items")
                assertContains(labels, "Null")
                assertContains(labels, "Length 0")
                assertContains(labels, "Length 5")
                assertContains(svg, "Runtime type arguments")
                assertFalse(svg.contains("Example lengths"))
                val doc = parse(svg)
                val frames = doc.getElementsByTagNameNS("*", "g")
                val strings = (0 until frames.length).map { frames.item(it) as Element }
                    .filter { it.getAttribute("aria-label") == "String" }
                val stringWidths = strings.map { (it.getElementsByTagNameNS("*", "rect").item(0) as Element).getAttribute("width").toInt() }
                assertEquals(listOf(4 * 16, (4 + 5) * 16), stringWidths)
                assertEquals((0 until record.bytes.size step 8).toList(),
                    Regex("""\+(\d+) B""").findAll(svg).map { it.groupValues[1].toInt() }.toList())
                val rects = doc.getElementsByTagNameNS("*", "rect")
                val cells = (0 until rects.length).map { rects.item(it) as Element }.filter { it.hasAttribute("data-bytes") }
                assertEquals(record.bytes.size, cells.sumOf { it.getAttribute("data-bytes").toInt() })
                assertTrue(cells.any { it.getAttribute("data-bytes") == "5" && it.getAttribute("width") == "80" })
                assertFails { diagram.render(record.copy(bytes = record.bytes.copyOf(record.bytes.size - 1))) }
                assertFailsWith<IllegalArgumentException> { diagram.render(record.copy(bytes = record.bytes + 0)) }
            }
        }
    }

    @Test
    fun optionalHeaderEndsAtTheFirstPayloadByteForAGenericRootWithHardReferences() {
        MVStoreByteStore(directory.resolve("header.mv")).use { bytes ->
            val store = bytes.timebillStore { referenceClass<Messages>() }
            val registry = store.classRegistry
            val list = registry.layoutFor(ArrayList::class)
            val target = registry.layoutFor(Messages::class)
            val type = TypeRef<ArrayList<Messages>>(list.id, false, list.kind,
                listOf(TypeRef<Messages>(target.id, false, target.kind)))
            val child = Messages(emptyList())
            val id = store.session().use { session -> session.put(arrayListOf(child, child), type).also { session.commit() } }
            bytes.session().use { raw ->
                val record = raw.load(id)
                assertEquals(2, record.hardReferences.size)
                assertEquals(1, record.type.arguments.size)
                val diagram = ClassLayoutDiagram(registry)
                assertFalse(diagram.render(record).contains("Record header"))
                val headerSize = record.mvRecordHeader().size
                val svg = parse(diagram.render(id, raw, includeHeader = true)).documentElement
                val sections = (0 until svg.childNodes.length).mapNotNull { svg.childNodes.item(it) as? Element }
                    .filter { it.hasAttribute("aria-label") }
                assertEquals(listOf("Record header · $headerSize bytes", "Object payload · ${record.bytes.size} bytes"),
                    sections.map { it.getAttribute("aria-label") })
                val headerPosition = sections.first().getAttribute("transform")
                assertEquals(headerPosition.replace("translate(24,", "translate(${24 + headerSize * 16},"), sections.last().getAttribute("transform"))
                val headerRect = sections.first().getElementsByTagNameNS("*", "rect").item(0) as Element
                assertEquals(headerSize * 16, headerRect.getAttribute("width").toInt())
            }
        }
    }

    data class Nested(val items: List<List<Int?>>)

    @Test
    fun nestedCollectionsKeepBothCountsAndTheLeafPresenceFlag() {
        MVStoreByteStore(directory.resolve("nested.mv")).use { bytes ->
            val registry = bytes.timebillStore { referenceClass<Nested>() }.classRegistry
            val texts = labels(ClassLayoutDiagram(registry).render(registry.layoutFor(Nested::class)))
            assertEquals(2, texts.count { it == "Count n" })
            assertContains(texts, "Present?")
            assertContains(texts, "Boolean")
            assertContains(texts, "1 byte")
            assertFalse("Recursive payload" in texts)
        }
    }

    @Test
    fun softReferenceOnlyEmitsHistoryId() {
        MVStoreByteStore(directory.resolve("soft.mv")).use { bytes ->
            val registry = bytes.timebillStore {
                valueClass<Day> { property(Day::task) { softReference() } }
            }.classRegistry
            val texts = labels(ClassLayoutDiagram(registry).render(registry.layoutFor(Day::class)))
            assertContains(texts, "task · Soft reference · Task")
            assertFalse("revisionId" in texts)
            assertEquals(1, texts.count { it == "UUID" })
        }
    }
}
