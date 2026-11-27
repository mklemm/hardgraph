/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill.model


/** Immutable Timebill embedded value for Address. */
data class Address(
    val company: String,
    val department: String?,
    val person: String?,
    val streetAddress: String,
    val postalCode: String,
    val city: String,
)
