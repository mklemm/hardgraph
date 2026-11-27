/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill.model

import java.time.OffsetDateTime
import java.util.UUID
import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.meta.Identifiable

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
) : Identifiable
