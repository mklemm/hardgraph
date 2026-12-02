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

/** Immutable Timebill record for TimesheetBaseline. */
data class TimesheetBaseline(
    override val id: VersionId,
    val sourceId: UUID,
    val timesheetId: VersionId,
    val timestamp: OffsetDateTime,
    val number: Int,
    val year: Int,
    val monthInYear: Int,
    val version: Int,
    val projectId: VersionId,
    val days: List<DayBaseline>,
    val digest: BinaryValue,
    val approvals: List<TimesheetApproval>,
) : RevisionIdentifiable
