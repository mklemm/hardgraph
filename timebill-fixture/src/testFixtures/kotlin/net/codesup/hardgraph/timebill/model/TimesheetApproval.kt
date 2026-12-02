/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill.model

import net.codesup.hardgraph.core.codecs.BinaryValue
import java.time.OffsetDateTime
import java.util.UUID
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.meta.RevisionIdentifiable

/** Immutable Timebill record for TimesheetApproval. */
data class TimesheetApproval(
    override val id: VersionId,
    val sourceId: UUID,
    val timesheetBaselineId: VersionId,
    val isApproved: Boolean,
    val rejectionReason: String?,
    val timestamp: OffsetDateTime,
    val digest: BinaryValue,
    val signedPdf: BinaryValue,
    val user: User,
    val role: String,
    val userName: String,
    val userEmail: String,
) : RevisionIdentifiable
