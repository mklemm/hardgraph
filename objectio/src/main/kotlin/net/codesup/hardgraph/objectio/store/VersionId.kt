package net.codesup.hardgraph.objectio.store

import java.util.UUID

/**
 * @author Mirko Klemm 2026-11-25
 *
 */
data class VersionId(val objectId:UUID, val id: UUID) {
}
