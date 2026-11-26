package net.codesup.hardgraph.objectio.meta

enum class TypeKind {
    Primitive,
    ValueType,
    /** Hard reference to an exact object version. */
    ReferenceType,
    /** Reference to the latest visible version of an object history. */
    SoftReferenceType
}
