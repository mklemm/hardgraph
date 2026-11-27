/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package com.kscs.timebill.persistence.entities


/** Timebill field-access mapping for DayEmbeddable. */
open class DayEmbeddable {
    open var dayInMonth: Int = 0
    open var totalMinutes: Int = 0
    open lateinit var remark: String
    open lateinit var task: TaskEntity

    init {
        remark = ""
    }
}
