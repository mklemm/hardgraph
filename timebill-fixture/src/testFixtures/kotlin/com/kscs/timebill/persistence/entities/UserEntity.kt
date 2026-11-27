/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package com.kscs.timebill.persistence.entities

import java.util.UUID

/** Timebill field-access mapping for UserEntity. */
open class UserEntity {
    open lateinit var id: UUID
    open lateinit var workspace: WorkspaceEntity
    open lateinit var name: String
    open lateinit var email: String
    open var version: Int = 0
    open lateinit var roles: MutableSet<RoleEntity>
    open lateinit var password: ByteArray
    open lateinit var passwordSalt: ByteArray

    init {
        id = UUID.randomUUID()
        roles = linkedSetOf()
    }
}
