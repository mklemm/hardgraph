/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package com.kscs.timebill.model

/** Persisted Timebill mail queue states. */
enum class InvoiceMailState { QUEUED, PREPARING, SENDING, ACCEPTED, FAILED, UNCONFIRMED }
