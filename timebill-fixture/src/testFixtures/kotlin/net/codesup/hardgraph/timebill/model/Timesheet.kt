/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill.model

import java.util.UUID
import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.meta.Identifiable

/** Immutable Timebill record for Timesheet. */
data class Timesheet(
    override val id: VersionId,
    val sourceId: UUID,
    val number: Int,
    val year: Int,
    val monthInYear: Int,
    val version: Int,
    val updateSequence: Long,
    val projectId: VersionId,
    val days: List<Day>,
    val baselines: List<TimesheetBaseline>,
) : Identifiable
