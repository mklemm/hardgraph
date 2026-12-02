/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill.model

import java.math.BigDecimal
import java.util.UUID
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.meta.RevisionIdentifiable

/** Immutable Timebill record for Task. */
data class Task(
    override val id: VersionId,
    val sourceId: UUID,
    val key: String,
    val description: String,
    val unit: String,
    val rate: BigDecimal,
    val workspaceId: VersionId,
) : RevisionIdentifiable
