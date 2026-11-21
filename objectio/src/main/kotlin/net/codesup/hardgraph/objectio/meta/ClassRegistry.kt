package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.IdentityStrategy
import net.codesup.hardgraph.objectio.serializers.ObjectBuilderStrategy

/**
 * @author Mirko Klemm 2026-11-20
 *
 */
class ClassRegistry(val identityStrategy: IdentityStrategy, val objectBuilderStrategy: ObjectBuilderStrategy, val classes: List<ClassLayout<*>>) {


    val classesById by lazy {
        classes.associateBy { it.id }
    }
    val classesByName by lazy {
        classes.associateBy { it.kClass.qualifiedName }
    }
    val classesByClass by lazy {
        classes.associateBy { it.kClass }
    }
}

