package net.codesup.hardgraph.objectio.store

import net.codesup.hardgraph.objectio.meta.TypeKind
import java.util.UUID

data class StoredTypeRef(val typeId: UUID, val isNullable: Boolean, val kind: TypeKind)
