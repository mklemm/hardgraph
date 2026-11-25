package net.codesup.hardgraph.objectio.store

data class StoredObject(val type: StoredType, val bytes: ByteArray, val pinned: Boolean = false)
