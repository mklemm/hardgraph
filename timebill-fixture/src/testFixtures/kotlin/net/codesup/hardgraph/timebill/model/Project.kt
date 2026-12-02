/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill.model

import java.math.BigDecimal
import java.util.UUID
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.meta.RevisionIdentifiable

/** Immutable Timebill record for Project. */
data class Project(
    override val id: VersionId,
    val sourceId: UUID,
    val number: Int,
    val name: String,
    val timesheetEmail: String,
    val timesheetMailText: String,
    val timesheetMailCc: String,
    val timesheetMailBcc: String,
    val timesheetMailSubject: String,
    val rate: BigDecimal,
    val taxRate: BigDecimal,
    val lastTimesheetNumber: Int,
    val customerId: VersionId,
    val defaultTask: Task?,
    val timesheets: List<Timesheet>,
) : RevisionIdentifiable
