package net.jarvis.agent.tools.local

import kotlinx.coroutines.runBlocking
import net.jarvis.agent.core.Args
import net.jarvis.agent.core.FixedClock
import net.jarvis.agent.tools.local.db.FakeJarvisDao
import net.jarvis.agent.tools.local.db.RoomJournal
import net.jarvis.agent.tools.local.db.RoomLocalStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Блок 18: шифрование файла экспорта (AES-256-GCM, случайный nonce, тег целостности). */
class ExportEnvelopeTest {

    private val key = ByteArray(32) { it.toByte() }

    private class MemorySink : ExportSink {
        var last: ByteArray? = null
        var lastName: String? = null

        override suspend fun write(name: String, bytes: ByteArray): ExportResult {
            last = bytes
            lastName = name
            return ExportResult.Written(name, bytes.size.toLong())
        }

        override suspend fun readLast(): ByteArray? = last
    }

    private fun tool(sink: ExportSink): DataExportTool {
        val dao = FakeJarvisDao()
        return DataExportTool(RoomLocalStore(dao), RoomJournal(dao), sink, FixedClock(1_700_000_000_000L))
    }

    @Test
    fun sealedEnvelopeRoundTrips() {
        val plain = "выгрузка агента".toByteArray(Charsets.UTF_8)
        val sealed = ExportEnvelope.seal(plain, key)
        assertTrue(ExportEnvelope.isSealed(sealed))
        assertFalse(ExportEnvelope.isPlainZip(sealed))
        assertArrayEquals(plain, ExportEnvelope.open(sealed, key))
    }

    @Test
    fun twoExportsOfSameContentDiffer() {
        val plain = "одинаковое содержимое".toByteArray(Charsets.UTF_8)
        val first = ExportEnvelope.seal(plain, key)
        val second = ExportEnvelope.seal(plain, key)
        assertFalse("nonce должен быть случайным на каждый файл", first.contentEquals(second))
        assertArrayEquals(plain, ExportEnvelope.open(first, key))
        assertArrayEquals(plain, ExportEnvelope.open(second, key))
    }

    @Test
    fun tamperingAndWrongKeyAreDetected() {
        val sealed = ExportEnvelope.seal("данные".toByteArray(Charsets.UTF_8), key)
        val tampered = sealed.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        assertNull(ExportEnvelope.open(tampered, key))
        assertNull(ExportEnvelope.open(sealed.copyOf(sealed.size - 3), key))
        assertNull(ExportEnvelope.open(sealed, ByteArray(32) { 9 }))
        assertNull("старый ZIP не считается зашифрованным", ExportEnvelope.open(byteArrayOf(0x50, 0x4B, 3, 4, 5, 6), key))
    }

    @Test
    fun exportThroughEncryptingSinkWritesSealedFileAndVerifiesIt() = runBlocking {
        val memory = MemorySink()
        val tool = tool(EncryptingExportSink(memory, AesGcmExportCipher(key)))
        val result = tool.execute(Args.EMPTY, "u1")
        assertTrue(result.ok)
        val written = memory.last!!
        assertTrue(ExportEnvelope.isSealed(written))
        assertFalse(ExportEnvelope.isPlainZip(written))
        assertTrue(memory.lastName!!.endsWith(".jrvx"))
        assertNotNull(ExportBuilder.counts(ExportEnvelope.open(written, key)!!))
        assertTrue("проверка читает и расшифровывает последний файл", tool.verify(Args.EMPTY))
    }

    @Test
    fun exportWithoutCipherKeepsPlainZip() = runBlocking {
        val memory = MemorySink()
        val result = tool(memory).execute(Args.EMPTY, "u2")
        assertTrue(result.ok)
        assertTrue(memory.lastName!!.endsWith(".zip"))
        assertTrue(ExportEnvelope.isPlainZip(memory.last!!))
        assertEquals(null, ExportEnvelope.open(memory.last!!, key))
    }

    @Test
    fun encryptingSinkRefusesTamperedFileOnVerify() = runBlocking {
        val memory = MemorySink()
        val tool = tool(EncryptingExportSink(memory, AesGcmExportCipher(key)))
        assertTrue(tool.execute(Args.EMPTY, "u3").ok)
        memory.last = memory.last!!.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        assertFalse("подмена файла должна ловиться тегом", tool.verify(Args.EMPTY))
    }
}
