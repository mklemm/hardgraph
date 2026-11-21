package net.codesup.hardgraph.objectio.buffer

import java.util.UUID

/**
 * @author Mirko Klemm 2026-11-20
 *
 */
sealed interface Reference {
    val uuid: UUID
}

data class OpenReference(val typeId: UUID, override val uuid: UUID) : Reference

data class FinalReference(override val uuid: UUID) : Reference
