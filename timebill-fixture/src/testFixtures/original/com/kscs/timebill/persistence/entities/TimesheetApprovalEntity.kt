package com.kscs.timebill.persistence.entities

import com.kscs.timebill.model.TimesheetApproval
import com.kscs.timebill.model.User
import com.kscs.timebill.persistence.secureHash
import net.codesup.util.basen.AnyBaseEncoder
import java.io.DataOutput
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.*
import kotlin.uuid.toKotlinUuid

/**
 * @author Mirko Klemm 2026-11-12
 *
 */
open class TimesheetApprovalEntity() {
    open lateinit var id: UUID
    open lateinit var timesheetBaseline: TimesheetBaselineEntity
    open var isApproved: Boolean = false
    open var rejectionReason: String? = null
    open lateinit var timestamp: OffsetDateTime
    open lateinit var digest: ByteArray
    /** Final signed artifact. Owned by this decision and deleted with its row; never exposed in JSON/XML snapshots. */
    open lateinit var signedPdf: ByteArray
    open lateinit var user: UserEntity
    open lateinit var role: String
    open lateinit var userName: String
    open lateinit var userEmail: String

    init {
        id = UUID.randomUUID()
        timestamp = OffsetDateTime.now(ZoneOffset.UTC)
    }

    constructor(
        timesheetBaseline: TimesheetBaselineEntity,
        user: UserEntity,
        role: String,
        isApproved: Boolean,
        rejectionReason: String?,
    ) : this() {
        this.timesheetBaseline = timesheetBaseline
        this.user = user
        this.role = role
        this.isApproved = isApproved
        this.rejectionReason = rejectionReason?.ifEmpty { null }
        userName = user.name
        userEmail = user.email
        this.digest = secureHash(::hashFields)
    }

    fun hashFields(output: DataOutput) {
        timesheetBaseline.hashFields(output)
        output.writeLong(timestamp.toEpochSecond())
        output.writeInt(timestamp.nano)
        output.writeBoolean(isApproved)
        output.writeUTF(rejectionReason.orEmpty())
        output.writeUTF(userEmail)
        // Existing approvals are migrated as approver. Preserve their original digest bytes;
        // other roles add a tag, so moving any approval between roles invalidates its digest.
        if (role != "approver") output.writeUTF(role)
    }

    fun checkDigest(): Boolean {
        val actual = secureHash { hashFields(it) }
        return digest.contentEquals(actual)
    }

    fun snapshot(): TimesheetApproval = TimesheetApproval(
        id.toKotlinUuid(),
        timesheetBaseline.id.toKotlinUuid(),
        isApproved,
        rejectionReason,
        timestamp.withOffsetSameInstant(ZoneOffset.UTC).toString(), AnyBaseEncoder.BASE_62.encode(digest),
        User(user.id.toKotlinUuid(), userName, userEmail), role
    )
}
