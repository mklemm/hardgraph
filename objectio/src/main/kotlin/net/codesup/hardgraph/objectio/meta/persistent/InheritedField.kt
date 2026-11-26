package net.codesup.hardgraph.objectio.meta.persistent

import net.codesup.hardgraph.objectio.store.VersionId

internal data class InheritedField(val declaringLayout: VersionId, val field: StoredPropertyLayout)
