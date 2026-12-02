/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */
package net.codesup.hardgraph.web

import net.codesup.hardgraph.mvstore.MVStoreRecordHeaders
import net.codesup.hardgraph.maintenance.StoredLayoutDiagram
import jakarta.json.JsonObject
import jakarta.ws.rs.*
import jakarta.ws.rs.core.*
import jakarta.ws.rs.ext.Providers
import net.codesup.hardgraph.core.meta.persistent.*
import net.codesup.hardgraph.core.store.*
import java.net.URI
import java.util.Base64
import java.util.UUID

/** Jakarta REST access to the ObjectStore supplied by the application's ContextResolver. */
@Path("/")
@Produces(MediaType.APPLICATION_JSON, MediaType.APPLICATION_XML, MediaType.TEXT_HTML)
class HardgraphResource {
    @Context private lateinit var providers: Providers
    @Context private lateinit var uri: UriInfo
    @Context private lateinit var request: Request

    private val store: ObjectStore get() = checkNotNull(providers.getContextResolver(ObjectStore::class.java,
        MediaType.WILDCARD_TYPE)?.getContext(ObjectStore::class.java)) { "Register a ContextResolver<ObjectStore>" }

    private fun link(path: String, history: UUID, revision: UUID? = null): URI =
        uri.baseUriBuilder.path(path).path(history.toString()).apply { revision?.let { path(it.toString()) } }.build()

    private fun meta(id: VersionId) = link("meta", id.objectId, id.revisionId)
    private fun obj(id: VersionId) = link("objects", id.objectId, id.revisionId)

    /** Serves the browser stylesheet from the same API base as the HTML pages. */
    @GET @Path(BrowserPage.STYLESHEET_PATH) @Produces("text/css")
    fun stylesheet(): String = BrowserPage.css

    /** Browses published layouts, indexes, keys and matching revisions from the application root. */
    @GET @Produces(MediaType.TEXT_HTML)
    fun overview(@QueryParam("index") index: String?, @QueryParam("key") key: String?): String =
        store.byteStore.session().use { StoreBrowser(uri.baseUri).page(it, index, key) }

    /** Returns the latest available object revision. */
    @GET @Path("objects/{id}")
    fun latestObject(@PathParam("id") id: String, @QueryParam("includeHeader") @DefaultValue("false") includeHeader: Boolean) =
        readObject(uuid(id), null, includeHeader)

    /** Returns one immutable object revision. */
    @GET @Path("objects/{id}/{revision}")
    fun objectRevision(@PathParam("id") id: String, @PathParam("revision") version: String,
                       @QueryParam("includeHeader") @DefaultValue("false") includeHeader: Boolean) =
        readObject(uuid(id), revision(version), includeHeader)

    private fun readObject(history: UUID, version: UUID?, includeHeader: Boolean) = store.byteStore.session().use { tx ->
        val id = version?.let { VersionId(history, it) } ?: tx.latestId(history) ?: throw NotFoundException()
        if (tx.probeType(id) == null) throw NotFoundException()
        val record = tx.load(id)
        val schema = tx.readSchema()
        val value = schema.readLinkedPayload(record, ::obj, { link("objects", it) },
            runtimeValue = { name, item -> mapOf("@type" to name, "value" to item) }, codecs = store.classRegistry.scalarReaders)
        val tree = mapOf("self" to obj(id), "layout" to meta(record.type.typeId),
            "type" to schema.layout(record.type.typeId)!!.layout.className, "value" to value)
        val representation = Representation(request, BrowserPage(uri.baseUri))
        if (!representation.isHtml) return@use representation.response(tree)

        val headers = store.byteStore as? MVStoreRecordHeaders
        val header = if (includeHeader) {
            headers?.recordHeader(record) ?: throw BadRequestException("This backend does not expose an MVStore record header")
        } else null
        val svg = StoredLayoutDiagram(schema).renderRecord(id, record, store.classRegistry.scalarReaders, header) { target, revision ->
            link("objects", target, revision)
        }
        // The toggle stays with this revision even if the history advances.
        val toggle = headers?.let {
            UriBuilder.fromUri(obj(id)).apply { if (!includeHeader) queryParam("includeHeader", true) }.build()
        }
        representation.objectPage(tree, svg, toggle, includeHeader)
    }

    /** Returns the current published schema head. */
    @GET @Path("meta/{id}")
    fun latestLayout(@PathParam("id") id: String) = readLayout(uuid(id), null)

    /** Returns an exact published schema revision and its predecessor. */
    @GET @Path("meta/{id}/{revision}")
    fun layoutRevision(@PathParam("id") id: String, @PathParam("revision") version: String) =
        readLayout(uuid(id), revision(version))

    /** Lists object revisions written with this exact schema revision, across all type arguments. */
    @GET @Path("meta/{id}/{revision}/objects") @Produces(MediaType.TEXT_HTML)
    fun layoutObjects(@PathParam("id") id: String, @PathParam("revision") version: String): String {
        val layout = VersionId(uuid(id), revision(version))
        return store.byteStore.session().use { StoreBrowser(uri.baseUri).layoutObjects(it, layout) }
    }

    private fun readLayout(history: UUID, version: UUID?) = store.byteStore.session().use { tx ->
        val id = version?.let { VersionId(history, it) } ?: tx.schemaHead(history) ?: throw NotFoundException()
        val schema = tx.readSchema()
        val layout = schema.layout(id) ?: throw NotFoundException()
        val representation = Representation(request, BrowserPage(uri.baseUri))
        if (representation.isHtml) {
            val links = buildMap {
                put("Store overview", uri.baseUri)
                put("Stored objects", UriBuilder.fromUri(meta(id)).segment("objects").build())
                put("Exact schema revision", meta(id))
                layout.previousVersion?.let { put("Previous revision", meta(it.id)) }
                put("Wire layout", meta(layout.wireLayoutId))
            }
            return@use representation.htmlResponse(StoredLayoutDiagram(schema).renderHtml(layout, links = links, stylesheet = BrowserPage(uri.baseUri).stylesheet))
        }
        representation.response(mapOf("self" to meta(id), "previous" to layout.previousVersion?.id?.let(::meta),
            "wireLayout" to meta(layout.wireLayoutId), "schema" to schemaTree(layout.layout, ::meta) { link("meta", it) }))
    }

    /** Looks up UTF-8 text or base64url-encoded binary equality keys. */
    @GET @Path("indices/{name}/{key}")
    fun index(@PathParam("name") name: String, @PathParam("key") key: String, @QueryParam("encoding") encoding: String?) =
        store.byteStore.session().use { tx ->
            if (tx.indexes().none { it.name == name }) throw NotFoundException()
            val indexKey = when (encoding) {
                null, "text" -> IndexKey.text(key)
                "base64url" -> try { IndexKey.bytes(Base64.getUrlDecoder().decode(key)) }
                    catch (_: IllegalArgumentException) { throw BadRequestException("Invalid base64url key") }
                else -> throw BadRequestException("Unknown key encoding")
            }
            Representation(request, BrowserPage(uri.baseUri)).response(mapOf("index" to name, "matches" to tx.lookupIndex(name, indexKey).map(::obj)))
        }

    /** Creates a pinned object in a new history and returns its exact location. */
    @POST @Path("objects") @Consumes(MediaType.APPLICATION_JSON)
    fun create(body: JsonObject) = write(null, null, body)

    /** Appends a server-assigned revision to an existing history. */
    @POST @Path("objects/{id}") @Consumes(MediaType.APPLICATION_JSON)
    fun append(@PathParam("id") id: String, body: JsonObject) = write(uuid(id), null, body)

    /** Creates a revision at a client-supplied immutable address. */
    @PUT @Path("objects/{id}/{revision}") @Consumes(MediaType.APPLICATION_JSON)
    fun put(@PathParam("id") id: String, @PathParam("revision") version: String, body: JsonObject) =
        write(uuid(id), revision(version), body)

    private fun write(history: UUID?, version: UUID?, body: JsonObject): Response {
        val representation = Representation(request, BrowserPage(uri.baseUri))
        return store.session().use { session ->
            val latest = history?.let(session::latestId)
            val id = when {
                version != null -> VersionId(requireNotNull(history), version)
                history == null -> VersionId(UUID.randomUUID())
                else -> latest?.next() ?: throw NotFoundException()
            }
            if (session.storeSession.probeType(id) != null) throw WebApplicationException(409)
            val decoder = JsonObjectInput(session, uri.baseUri)
            val layout = decoder.layout(body)
            if (latest != null && session.storeSession.probeType(latest)!!.typeId.objectId != layout.id.objectId)
                throw WebApplicationException("Object history has a different layout", 409)
            if (layout.typeParameters.isNotEmpty()) throw BadRequestException("A root must have a concrete, non-generic layout")
            val value = decoder.build(layout, body["value"] ?: throw BadRequestException("Missing value"), rootId = id)
            session.put(id, value)
            val response = representation.response(mapOf("self" to obj(id), "layout" to meta(layout.id)), obj(id))
            session.commit()
            response
        }
    }
}

internal fun uuid(text: String): UUID = try {
    UUID.fromString(text).also { require(it.toString().equals(text, ignoreCase = true)) }
} catch (_: IllegalArgumentException) { throw BadRequestException("Expected a UUID") }

internal fun revision(text: String) = uuid(text).also {
    if (it.version() != 7 || it.variant() != 2) throw BadRequestException("Expected an RFC UUIDv7")
}
