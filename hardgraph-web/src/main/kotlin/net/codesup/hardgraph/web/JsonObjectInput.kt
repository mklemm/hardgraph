/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */
package net.codesup.hardgraph.web

import jakarta.json.*
import jakarta.json.bind.JsonbException
import jakarta.ws.rs.BadRequestException
import net.codesup.hardgraph.core.codecs.*
import net.codesup.hardgraph.core.codecs.impl.resolvePropertyFields
import net.codesup.hardgraph.core.meta.*
import net.codesup.hardgraph.core.meta.persistent.*
import net.codesup.hardgraph.core.store.*
import java.net.URI
import kotlin.reflect.KClass
import kotlin.reflect.jvm.jvmErasure

/** Feeds JSON values to the registered domain builders using the same ordered slots as the binary decoder. */
internal class JsonObjectInput(private val session: ServerSession, private val base: URI) {
    private val registry = session.service.classRegistry
    private val codecs = session.codecContext

    fun layout(input: JsonObject): ClassLayout<*> {
        val name = (input["type"] as? JsonString)?.string ?: throw BadRequestException("Missing type")
        return registry.classes.singleOrNull { it.kClass.java.name == name } ?: throw BadRequestException("Unknown type")
    }

    fun <T : Any> build(layout: ClassLayout<T>, input: JsonValue, args: List<CodecArgument<*>> = emptyList(), rootId: VersionId? = null): T {
        val builder = layout.objectBuilderFactory
        return when (val encoding = layout.payloadEncoding) {
            PayloadEncoding.OrderedProperties -> {
                val fields = layout.resolvePropertyFields(registry)
                val values = input as? JsonObject ?: throw BadRequestException("Expected property object")
                if ((values.keys - fields.filter { it.transientDefault == null }.map { it.storedName }.toSet()).isNotEmpty())
                    throw BadRequestException("Unknown or transient property")
                val target = builder.objectBuilder(layout)
                target.beginObject(BuilderInput(args))
                for (field in fields) {
                    if (field.transientDefault != null) target.acceptTransient(field)
                    else {
                        val inputValue = when {
                            rootId != null && field.prop.name == "id" &&
                                Identifiable::class.java.isAssignableFrom(layout.kClass.java) ->
                                Json.createValue(rootId.objectId.toString())
                            rootId != null && field.prop.name == "id" &&
                                RevisionIdentifiable::class.java.isAssignableFrom(layout.kClass.java) ->
                                Json.createObjectBuilder().add("objectId", rootId.objectId.toString())
                                    .add("revisionId", rootId.revisionId.toString()).build()
                            else -> values[field.storedName] ?: JsonValue.NULL
                        }
                        property(target, field, args, inputValue)
                    }
                }
                target.build()
            }
            is PayloadEncoding.Content -> {
                val root = bind(encoding.root, args)
                val target = builder.objectBuilder(layout)
                target.beginObject(BuilderInput(args, root))
                if (root is Content.Repeat) array(input).forEach { target.accept(BuilderValue.Embedded(content(root.item, it))) }
                else target.accept(BuilderValue.Embedded(content(root, input)))
                target.build()
            }
            else -> scalar(layout.kClass, input)
        }
    }

    private fun <P : Any, T : Any> property(target: ObjectBuilder<P>, field: PropertyLayout<P, T>,
                                              args: List<CodecArgument<*>>, input: JsonValue) {
        val bound = codecs.bindArgument(field.type, args, field.prop.returnType.jvmErasure)
        target.accept(BuilderValue.Property(field, decoded(bound, input)))
    }

    private fun bind(root: Content<StoredTypeRef>, args: List<CodecArgument<*>>): Content<CodecArgument<*>> = when (root) {
        is Content.Slot -> Content.Slot(codecs.bindArgument(root.type, args))
        is Content.Group -> Content.Group(root.members.map { bind(it, args) })
        is Content.Repeat -> Content.Repeat(bind(root.item, args))
    }

    private fun array(input: JsonValue) = input as? JsonArray ?: throw BadRequestException("Expected an array")

    private fun content(root: Content<CodecArgument<*>>, input: JsonValue): DecodedContent = when (root) {
        is Content.Slot -> decoded(root.type, input)
        is Content.Repeat -> DecodedContent.Repeated(array(input).map { content(root.item, it) })
        is Content.Group -> {
            val members = array(input)
            if (members.size != root.members.size) throw BadRequestException("Wrong group size")
            DecodedContent.Group(root.members.mapIndexed { i, member -> content(member, members[i]) })
        }
    }

    private fun <T : Any> decoded(arg: CodecArgument<T>, input: JsonValue): DecodedValue<T> {
        val type = arg.codec.valueClass
        val value = when {
            input == JsonValue.NULL -> {
                if (!arg.type.isNullable) throw BadRequestException("Missing non-null value for ${type.simpleName}")
                null
            }
            arg.type.typeKind == TypeKind.Primitive -> scalar(type, input)
            arg.type.typeKind == TypeKind.ValueType -> {
                if (input is JsonObject && "@type" in input) {
                    val runtime = layout(Json.createObjectBuilder().add("type", input.getValue("@type")).build())
                    if (!type.javaObjectType.isAssignableFrom(runtime.kClass.javaObjectType))
                        throw BadRequestException("Incompatible inline type")
                    type.javaObjectType.cast(build(runtime, input["value"] ?: throw BadRequestException("Missing inline value"), arg.arguments))
                } else build(registry.layoutFor(type), input, arg.arguments)
            }
            else -> reference(type, input, arg.type.typeKind == TypeKind.SoftReferenceType)
        }
        return DecodedValue(arg, value)
    }

    private fun <T : Any> reference(type: KClass<T>, input: JsonValue, soft: Boolean): T {
        val href = ((input as? JsonObject)?.get("href") as? JsonString)?.string
            ?: throw BadRequestException("Expected a reference with href")
        val relative = try { base.relativize(base.resolve(href)) }
            catch (_: IllegalArgumentException) { throw BadRequestException("Invalid reference URI") }
        val parts = relative.rawPath.orEmpty().split('/')
        if (relative.isAbsolute || relative.rawQuery != null || relative.rawFragment != null ||
            parts.size != (if (soft) 2 else 3) || parts[0] != "objects") throw BadRequestException("Invalid object link")
        val history = uuid(parts[1])
        val id = if (soft) session.latestId(history) else VersionId(history, revision(parts[2]))
        if (id == null || session.storeSession.probeType(id) == null) throw BadRequestException("Missing reference target")
        val target = session.get(id, Any::class)
        if (!type.isInstance(target)) throw BadRequestException("Incompatible reference target")
        return type.javaObjectType.cast(target)
    }

    private fun <T : Any> scalar(type: KClass<T>, input: JsonValue): T {
        return try {
            val text = (input as? JsonString)?.string ?: input.toString()
            val value = when (type) {
                UByte::class -> text.toUByte()
                UShort::class -> text.toUShort()
                UInt::class -> text.toUInt()
                ULong::class -> text.toULong()
                VersionId::class -> {
                    val id = input as? JsonObject ?: throw BadRequestException("Expected revision identity")
                    VersionId(uuid((id["objectId"] as? JsonString)?.string.orEmpty()),
                        revision((id["revisionId"] as? JsonString)?.string.orEmpty()))
                }
                else -> return Representation.binding.fromJson(input.toString(), type.javaObjectType)
            }
            type.javaObjectType.cast(value)
        } catch (e: JsonbException) { throw BadRequestException("Invalid ${type.simpleName} value", e) }
        catch (e: NumberFormatException) { throw BadRequestException("Invalid numeric value", e) }
    }
}
