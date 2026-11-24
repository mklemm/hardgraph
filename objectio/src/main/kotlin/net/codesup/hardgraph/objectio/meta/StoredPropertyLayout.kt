package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.store.StoredTypeRef

data class StoredPropertyLayout(val name: String, val type: StoredTypeRef, val elementType: StoredTypeRef?, val mapKeyType: StoredTypeRef?)
