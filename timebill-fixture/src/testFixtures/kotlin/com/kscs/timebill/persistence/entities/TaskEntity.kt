/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package com.kscs.timebill.persistence.entities

import java.util.UUID
import java.math.BigDecimal

/** Timebill field-access mapping for TaskEntity. */
open class TaskEntity {
    open lateinit var id: UUID
    open lateinit var key: String
    open lateinit var description: String
    open lateinit var unit: String
    open lateinit var rate: BigDecimal
    open lateinit var workspace: WorkspaceEntity
}
