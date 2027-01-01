package net.jarvis.agent.tools.local.db

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.KeyGenerator

/** Блок 18: план открытия базы и обёртка ключа (чистые части шифрования БД). */
class DbCryptoTest {

    private fun aesKey() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun plaintextHeaderIsRecognized() {
        val header = "SQLite format 3\u0000rest of file".toByteArray(Charsets.US_ASCII)
        assertTrue(DbFilePlan.isPlaintextHeader(header))
        assertFalse(DbFilePlan.isPlaintextHeader(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16)))
    }

    @Test
    fun planDependsOnFileState() {
        assertEquals(DbOpenPlan.CREATE_ENCRYPTED, DbFilePlan.plan(exists = false, header = null))
        val plaintext = "SQLite format 3\u0000abc".toByteArray(Charsets.US_ASCII)
        assertEquals(DbOpenPlan.MIGRATE_PLAINTEXT, DbFilePlan.plan(exists = true, header = plaintext))
        assertEquals(DbOpenPlan.OPEN_ENCRYPTED, DbFilePlan.plan(exists = true, header = ByteArray(16) { it.toByte() }))
    }

    @Test
    fun keyEnvelopeRoundTrip() {
        val key = aesKey()
        val raw = DbKeyEnvelope.randomKey()
        assertEquals(32, raw.size)
        val blob = DbKeyEnvelope.wrap(raw, key)
        assertNotNull(blob)
        assertFalse(blob.contains(raw.joinToString("") { it.toString() }))
        assertArrayEquals(raw, DbKeyEnvelope.unwrap(blob, key))
    }

    @Test
    fun keyEnvelopeRejectsWrongKeyAndTampering() {
        val key = aesKey()
        val raw = DbKeyEnvelope.randomKey()
        val blob = DbKeyEnvelope.wrap(raw, key)
        assertNull("чужой ключ не должен открывать обёртку", DbKeyEnvelope.unwrap(blob, aesKey()))
        val tampered = blob.toCharArray().also { chars -> chars[chars.size - 2] = if (chars[chars.size - 2] == 'A') 'B' else 'A' }
        assertNull("подмена обёртки должна ловиться тегом", DbKeyEnvelope.unwrap(String(tampered), key))
    }
}
