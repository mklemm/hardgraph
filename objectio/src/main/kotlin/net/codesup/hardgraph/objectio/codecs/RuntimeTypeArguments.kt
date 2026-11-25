package net.codesup.hardgraph.objectio.codecs

import kotlin.reflect.KClass
import kotlin.reflect.KType
import kotlin.reflect.KTypeParameter
import kotlin.reflect.full.allSupertypes

/** Infers runtime slots from the concrete arguments of a declared supertype. */
internal fun runtimeTypeArguments(declared: CodecArgument<*>, runtimeClass: KClass<*>): List<CodecArgument<*>> {
    val declaredClass = declared.codec.valueClass
    if (declared.type.arguments.isEmpty() && runtimeClass.typeParameters.isEmpty()) return emptyList()

    val supertype = runtimeClass.allSupertypes.firstOrNull { it.classifier == declaredClass }
    val description = "${runtimeClass.qualifiedName} as ${declaredClass.qualifiedName}"
    require(supertype != null && supertype.arguments.size == declared.arguments.size) {
        "Cannot resolve type arguments for $description"
    }
    val exact = mutableMapOf<KTypeParameter, CodecArgument<*>>()
    val nullable = mutableMapOf<KTypeParameter, CodecArgument<*>>()
    for ((pattern, argument) in supertype.arguments.zip(declared.arguments)) {
        val type = requireNotNull(pattern.type) { "Cannot infer type arguments from a star projection in $description" }
        matchTypeArgument(type, argument, exact, nullable)
    }
    return runtimeClass.typeParameters.map { parameter ->
        val argument = requireNotNull(exact[parameter]) { "Cannot infer type parameter ${parameter.name} for $description" }
        nullable[parameter]?.let { nullableArgument ->
            require(argument.type.copy(isNullable = true) == nullableArgument.type && argument.codec === nullableArgument.codec) {
                "Conflicting bindings for type parameter ${parameter.name} in $description"
            }
        }
        argument
    }
}

private fun matchTypeArgument(
    pattern: KType,
    argument: CodecArgument<*>,
    exact: MutableMap<KTypeParameter, CodecArgument<*>>,
    nullable: MutableMap<KTypeParameter, CodecArgument<*>>,
) {
    when (val classifier = pattern.classifier) {
        is KTypeParameter -> {
            require(!pattern.isMarkedNullable || argument.type.isNullable) {
                "Type argument for ${classifier.name} must be nullable"
            }
            val bindings = if (pattern.isMarkedNullable) nullable else exact
            val previous = bindings.putIfAbsent(classifier, argument)
            require(previous == null || previous == argument) {
                "Conflicting bindings for type parameter ${classifier.name}"
            }
        }
        is KClass<*> -> {
            require(classifier == argument.codec.valueClass && pattern.isMarkedNullable == argument.type.isNullable &&
                pattern.arguments.size == argument.arguments.size) {
                "Type argument ${argument.codec.valueClass.qualifiedName} does not match $pattern"
            }
            for ((nestedPattern, nestedArgument) in pattern.arguments.zip(argument.arguments)) {
                val type = requireNotNull(nestedPattern.type) { "Cannot infer type arguments from a star projection in $pattern" }
                matchTypeArgument(type, nestedArgument, exact, nullable)
            }
        }
        else -> throw IllegalArgumentException("Unsupported generic supertype argument $pattern")
    }
}
