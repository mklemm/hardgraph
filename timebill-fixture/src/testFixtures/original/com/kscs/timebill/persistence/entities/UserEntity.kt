package com.kscs.timebill.persistence.entities

import com.kscs.timebill.model.*
import kotlin.uuid.toKotlinUuid
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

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

    private fun hash(pwd: String): ByteArray {
        val spec = PBEKeySpec(pwd.toCharArray(), passwordSalt, 210_000, 256)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
        finally { spec.clearPassword() }
    }

    fun checkPassword(pwd: String): Boolean = MessageDigest.isEqual(password, hash(pwd))

    fun setPassword(pwd: String): ByteArray {
        passwordSalt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        password = hash(pwd)
        return password
    }

    fun snapshot() = User(id.toKotlinUuid(), name, email, version, roles.map { UserRole.valueOf(it.name) }.toSet())
}
