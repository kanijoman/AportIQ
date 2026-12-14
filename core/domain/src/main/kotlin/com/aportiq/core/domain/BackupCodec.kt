package com.aportiq.core.domain

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** What the encrypted backup says about the database it carries. */
data class BackupManifest(
    /** Room schema version of the database (`PRAGMA user_version`). */
    val schemaVersion: Int,
    val createdAtEpochMillis: Long,
    val databaseSha256: String,
    val databaseLength: Long
)

class OpenedBackup(val manifest: BackupManifest, val database: ByteArray)

/** Anything that stops a backup from being read; the message never carries data from the file. */
open class BackupException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** The file is not a backup of this format (or a version this app does not know). */
class BackupFormatException(message: String) : BackupException(message)

/** The backup is valid but was made by a newer schema than this app understands. */
class BackupVersionException : BackupException("The backup was made by a newer version of the app")

/** Wrong passphrase or altered file: authenticated encryption cannot tell them apart, and must not. */
class BackupDecryptionException : BackupException("Wrong passphrase or damaged backup")

/** The backup decrypted but its content does not match its manifest. */
class BackupIntegrityException(message: String, cause: Throwable? = null) : BackupException(message, cause)

/**
 * Encrypted, authenticated container of the portfolio database (#256): AES-256-GCM with a key derived from the user's
 * passphrase by PBKDF2-HMAC-SHA256 (fresh salt and nonce per backup). The header is authenticated as associated data,
 * so changing any byte of the file, header included, makes the backup unreadable. Layout:
 * `MAGIC | version(1) | iterations(4) | salt(16) | nonce(12) | ciphertext+tag`, where the plaintext is
 * `manifestLength(4) | manifest(UTF-8 key=value lines) | database`. The passphrase is never stored.
 */
object BackupCodec {
    val MAGIC = "AIQBACKUP".toByteArray(Charsets.US_ASCII)
    const val FORMAT_VERSION: Byte = 1
    const val DEFAULT_ITERATIONS = 600_000
    /** Ceiling for the work factor read from a file, so a crafted header cannot stall the device. */
    const val MAX_ITERATIONS = 5_000_000
    const val MIN_PASSPHRASE_LENGTH = 12
    /** A portfolio database is megabytes; anything near this is not one. */
    const val MAX_DATABASE_BYTES = 256L * 1024 * 1024

    private const val SALT_LENGTH = 16
    private const val NONCE_LENGTH = 12
    private const val KEY_BITS = 256
    private const val TAG_BITS = 128
    private const val TAG_BYTES = TAG_BITS / 8
    private const val INT_BYTES = 4
    private const val NEWLINE = "\n"
    private const val MAX_MANIFEST_BYTES = 4096
    private val headerLength = MAGIC.size + 1 + INT_BYTES + SALT_LENGTH + NONCE_LENGTH
    private val random = SecureRandom()

    @Suppress("LongParameterList") // Each argument is an independent input of one backup.
    fun seal(
        database: ByteArray,
        schemaVersion: Int,
        createdAtEpochMillis: Long,
        passphrase: CharArray,
        iterations: Int = DEFAULT_ITERATIONS
    ): ByteArray {
        require(passphrase.size >= MIN_PASSPHRASE_LENGTH) {
            "The passphrase needs at least $MIN_PASSPHRASE_LENGTH characters"
        }
        require(database.isNotEmpty() && database.size <= MAX_DATABASE_BYTES) { "The database size is not valid" }
        require(iterations in 1..MAX_ITERATIONS && schemaVersion > 0 && createdAtEpochMillis >= 0L) {
            "Backup parameters are not valid"
        }
        val salt = ByteArray(SALT_LENGTH).also(random::nextBytes)
        val nonce = ByteArray(NONCE_LENGTH).also(random::nextBytes)
        val header = ByteBuffer.allocate(headerLength).put(MAGIC).put(FORMAT_VERSION).putInt(iterations)
            .put(salt).put(nonce).array()
        val manifest = manifestText(
            BackupManifest(schemaVersion, createdAtEpochMillis, sha256(database), database.size.toLong())
        ).toByteArray(Charsets.UTF_8)
        val plaintext = ByteBuffer.allocate(INT_BYTES + manifest.size + database.size)
            .putInt(manifest.size).put(manifest).put(database).array()
        return header + cipher(Cipher.ENCRYPT_MODE, key(passphrase, salt, iterations), nonce, header).doFinal(plaintext)
    }

    fun open(sealed: ByteArray, passphrase: CharArray): OpenedBackup {
        val buffer = parseHeader(sealed)
        val header = sealed.copyOfRange(0, headerLength)
        val salt = ByteArray(SALT_LENGTH).also(buffer::get)
        val nonce = ByteArray(NONCE_LENGTH).also(buffer::get)
        val plaintext = try {
            cipher(Cipher.DECRYPT_MODE, key(passphrase, salt, buffer.iterations), nonce, header)
                .doFinal(sealed, headerLength, sealed.size - headerLength)
        } catch (_: GeneralSecurityException) {
            throw BackupDecryptionException()
        }
        return parsePlaintext(plaintext)
    }

    private class Header(val buffer: ByteBuffer, val iterations: Int) {
        fun get(into: ByteArray) {
            buffer.get(into)
        }
    }

    private fun parseHeader(sealed: ByteArray): Header {
        formatCheck(sealed.size >= headerLength + TAG_BYTES && sealed.copyOf(MAGIC.size).contentEquals(MAGIC)) {
            "Not an AportIQ backup"
        }
        val buffer = ByteBuffer.wrap(sealed, MAGIC.size, headerLength - MAGIC.size)
        formatCheck(buffer.get() == FORMAT_VERSION) { "Unsupported backup version" }
        val iterations = buffer.getInt()
        formatCheck(iterations in 1..MAX_ITERATIONS) { "Unsupported key derivation settings" }
        return Header(buffer, iterations)
    }

    private fun parsePlaintext(plaintext: ByteArray): OpenedBackup {
        integrityCheck(plaintext.size >= INT_BYTES) { "Backup content is incomplete" }
        val buffer = ByteBuffer.wrap(plaintext)
        val manifestLength = buffer.getInt()
        integrityCheck(manifestLength in 1..minOf(MAX_MANIFEST_BYTES, buffer.remaining())) {
            "Backup manifest is not valid"
        }
        val manifest = parseManifest(ByteArray(manifestLength).also(buffer::get).toString(Charsets.UTF_8))
        val database = ByteArray(buffer.remaining()).also(buffer::get)
        val matches = database.size.toLong() == manifest.databaseLength && sha256(database) == manifest.databaseSha256
        integrityCheck(matches) {
            "Backup content does not match its manifest"
        }
        return OpenedBackup(manifest, database)
    }

    private fun manifestText(manifest: BackupManifest) = listOf(
        "schema=${manifest.schemaVersion}", "createdAt=${manifest.createdAtEpochMillis}",
        "length=${manifest.databaseLength}", "sha256=${manifest.databaseSha256}"
    ).joinToString(separator = NEWLINE, postfix = NEWLINE)

    private fun formatCheck(ok: Boolean, message: () -> String) {
        if (!ok) throw BackupFormatException(message())
    }

    private fun integrityCheck(ok: Boolean, message: () -> String) {
        if (!ok) throw BackupIntegrityException(message())
    }

    private fun parseManifest(text: String): BackupManifest {
        val fields = text.lines().filter { it.isNotBlank() }
            .associate { it.substringBefore('=') to it.substringAfter('=') }
        try {
            return BackupManifest(
                schemaVersion = fields.getValue("schema").toInt(),
                createdAtEpochMillis = fields.getValue("createdAt").toLong(),
                databaseSha256 = fields.getValue("sha256"),
                databaseLength = fields.getValue("length").toLong()
            )
        } catch (invalid: NoSuchElementException) {
            throw BackupIntegrityException("Backup manifest is incomplete", invalid)
        } catch (invalid: NumberFormatException) {
            throw BackupIntegrityException("Backup manifest is not valid", invalid)
        }
    }

    private fun key(passphrase: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, iterations, KEY_BITS)
        try {
            val derived = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec)
            return SecretKeySpec(derived.encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun cipher(mode: Int, key: SecretKeySpec, nonce: ByteArray, aad: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key, GCMParameterSpec(TAG_BITS, nonce))
            updateAAD(aad)
        }

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
