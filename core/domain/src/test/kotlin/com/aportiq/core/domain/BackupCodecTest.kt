package com.aportiq.core.domain

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** #256: the ledger backup is encrypted with the user's passphrase, authenticated and checked for integrity. */
class BackupCodecTest {
    private val passphrase = "una contraseña larga y privada".toCharArray()
    private val database = ByteArray(4096) { (it * 31).toByte() }
    private val iterations = 1_000

    private fun sealed(
        data: ByteArray = database,
        schema: Int = 15,
        key: CharArray = passphrase,
        at: Long = 1_797_000_000_000L
    ) = BackupCodec.seal(data, schema, at, key, iterations)

    @Test fun aBackupOpensWithTheSamePassphraseAndKeepsItsManifest() {
        val opened = BackupCodec.open(sealed(), passphrase)

        assertArrayEquals(database, opened.database)
        assertEquals(15, opened.manifest.schemaVersion)
        assertEquals(1_797_000_000_000L, opened.manifest.createdAtEpochMillis)
        assertEquals(database.size.toLong(), opened.manifest.databaseLength)
        assertEquals(64, opened.manifest.databaseSha256.length)
    }

    @Test fun theSealedBytesDoNotContainThePlaintextAndDifferEveryTime() {
        val marker = "SENSITIVE-LEDGER-ROW".toByteArray()
        val first = sealed(data = marker + ByteArray(64))
        val second = sealed(data = marker + ByteArray(64))

        assertFalse(String(first, Charsets.ISO_8859_1).contains("SENSITIVE-LEDGER-ROW"))
        assertFalse(first.contentEquals(second)) // fresh salt and nonce each time
    }

    @Test fun aWrongPassphraseIsRefusedWithoutRevealingAnything() {
        val failure = assertThrows(BackupDecryptionException::class.java) {
            BackupCodec.open(sealed(), "otra contraseña distinta".toCharArray())
        }
        assertEquals("Wrong passphrase or damaged backup", failure.message)
    }

    @Test fun anyAlteredByteIsDetected() {
        val original = sealed()
        listOf(0, 12, original.size / 2, original.size - 1).forEach { position ->
            val tampered = original.copyOf().also { it[position] = (it[position].toInt() xor 0x01).toByte() }
            assertThrows("byte $position", BackupException::class.java) { BackupCodec.open(tampered, passphrase) }
        }
    }

    @Test fun aTruncatedOrForeignFileIsNotABackup() {
        assertThrows(BackupFormatException::class.java) { BackupCodec.open(ByteArray(10), passphrase) }
        assertThrows(BackupFormatException::class.java) { BackupCodec.open(ByteArray(200) { 7 }, passphrase) }
        assertThrows(BackupException::class.java) {
            BackupCodec.open(sealed().copyOf(40), passphrase)
        }
    }

    @Test fun aHeaderWithAnAbsurdWorkFactorIsRefusedBeforeDerivingAKey() {
        val bytes = sealed()
        // The iteration count sits right after the magic and the version byte; set it above the ceiling.
        val offset = BackupCodec.MAGIC.size + 1
        val huge = bytes.copyOf()
        java.nio.ByteBuffer.wrap(huge, offset, 4).putInt(BackupCodec.MAX_ITERATIONS + 1)
        assertThrows(BackupFormatException::class.java) { BackupCodec.open(huge, passphrase) }
    }

    @Test fun theDefaultWorkFactorIsAtLeastTheCurrentRecommendation() {
        assertTrue(BackupCodec.DEFAULT_ITERATIONS >= 600_000)
    }

    @Test fun aShortPassphraseIsNotAcceptedForANewBackup() {
        assertThrows(IllegalArgumentException::class.java) { sealed(key = "corta".toCharArray()) }
        assertEquals(12, BackupCodec.MIN_PASSPHRASE_LENGTH)
    }

    @Test fun anEmptyDatabaseIsNotABackup() {
        assertThrows(IllegalArgumentException::class.java) { sealed(data = ByteArray(0)) }
    }

    @Test fun twoBackupsOfTheSameDataOpenIndependently() {
        val a = sealed(key = "primera contraseña larga".toCharArray())
        val b = sealed(key = "segunda contraseña larga".toCharArray())
        assertArrayEquals(database, BackupCodec.open(a, "primera contraseña larga".toCharArray()).database)
        assertThrows(BackupDecryptionException::class.java) {
            BackupCodec.open(b, "primera contraseña larga".toCharArray())
        }
    }
}
