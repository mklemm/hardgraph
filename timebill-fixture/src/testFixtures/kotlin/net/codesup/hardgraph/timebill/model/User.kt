/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill.model

import net.codesup.hardgraph.core.codecs.BinaryValue
import java.util.UUID
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.meta.RevisionIdentifiable

/** Immutable Timebill record for User. */
data class User(
    override val id: VersionId,
    val sourceId: UUID,
    val workspaceId: VersionId,
    val name: String,
    val email: String,
    val version: Int,
    val roles: Set<Role>,
    val password: BinaryValue,
    val passwordSalt: BinaryValue,
) : RevisionIdentifiable
