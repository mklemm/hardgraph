/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.TypeRefTarget
import net.codesup.hardgraph.objectio.meta.persistent.ancestors
import net.codesup.hardgraph.objectio.meta.persistent.StoredTypeRef

/** Infer runtime slots from the supertype declaration of this exact runtime layout revision. */
internal fun ClassRegistry.runtimeTypeArguments(declared: CodecArgument<*>, runtime: ClassLayout<*>): List<CodecArgument<*>> {
    if (declared.type.arguments.isEmpty() && runtime.typeParameters.isEmpty()) return emptyList()

    val supertype = descriptor(runtime.id).ancestors(::descriptor).firstOrNull {
        it.typeId.objectId == declared.type.typeId.objectId
    }
    val description = "${runtime.kClass.qualifiedName} as ${declared.codec.valueClass.qualifiedName}"
    require(supertype != null && supertype.arguments.size == declared.arguments.size) {
        "Cannot resolve type arguments for $description"
    }
    val exact = mutableMapOf<Int, CodecArgument<*>>()
    val nullable = mutableMapOf<Int, CodecArgument<*>>()
    for ((pattern, argument) in supertype.arguments.zip(declared.arguments)) {
        matchTypeArgument(pattern, argument, exact, nullable)
    }
    return runtime.typeParameters.map { parameter ->
        val argument = requireNotNull(exact[parameter.index]) { "Cannot infer type parameter ${parameter.name} for $description" }
        nullable[parameter.index]?.let { nullableArgument ->
            require(argument.type.copy(isNullable = true) == nullableArgument.type && argument.codec === nullableArgument.codec) {
                "Conflicting bindings for type parameter ${parameter.name} in $description"
            }
        }
        argument
    }
}

private fun matchTypeArgument(
    pattern: StoredTypeRef,
    argument: CodecArgument<*>,
    exact: MutableMap<Int, CodecArgument<*>>,
    nullable: MutableMap<Int, CodecArgument<*>>,
) {
    when (val target = pattern.target) {
        is TypeRefTarget.Parameter -> {
            require(!pattern.isNullable || argument.type.isNullable) { "Type argument for $target must be nullable" }
            val bindings = if (pattern.isNullable) nullable else exact
            val previous = bindings.putIfAbsent(target.index, argument)
            require(previous == null || previous == argument) { "Conflicting bindings for $target" }
        }
        is TypeRefTarget.Layout -> {
            require(target.id.objectId == argument.type.typeId.objectId && pattern.isNullable == argument.type.isNullable &&
                pattern.arguments.size == argument.arguments.size) {
                "Type argument ${argument.codec.valueClass.qualifiedName} does not match $pattern"
            }
            for ((nested, bound) in pattern.arguments.zip(argument.arguments)) matchTypeArgument(nested, bound, exact, nullable)
        }
        is TypeRefTarget.History -> error("Supertype arguments must use exact layout revisions")
        TypeRefTarget.Star -> throw IllegalArgumentException("Cannot infer type arguments from a star projection")
    }
}
