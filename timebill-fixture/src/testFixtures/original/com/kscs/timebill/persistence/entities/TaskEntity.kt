package com.kscs.timebill.persistence.entities

import com.kscs.timebill.model.*
import kotlin.uuid.toKotlinUuid
import java.util.UUID
import java.math.BigDecimal

open class TaskEntity {
    open lateinit var id: UUID
    open lateinit var key: String
    open lateinit var description: String
    open lateinit var unit: String
    open lateinit var rate: BigDecimal
    open lateinit var workspace: WorkspaceEntity

    fun snapshot() = Task(id.toKotlinUuid(), key, description, unit, rate.toDouble())
}
