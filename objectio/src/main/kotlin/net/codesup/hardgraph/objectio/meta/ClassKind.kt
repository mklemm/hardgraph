package net.codesup.hardgraph.objectio.meta

enum class ClassKind {
    Class, Interface, Enum, Annotation, Object, CompanionObject, ValueClass, Record;

    val isInterface: Boolean get() = this == Interface || this == Annotation
}
