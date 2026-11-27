/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill.model

import java.util.UUID
import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.meta.Identifiable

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
) : Identifiable
