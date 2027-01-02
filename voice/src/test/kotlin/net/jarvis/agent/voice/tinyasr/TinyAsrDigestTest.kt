package net.jarvis.agent.voice.tinyasr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Блок 21 (M3): проверка SHA-256 файлов модели. Подменённый файл не проходит
 * проверку и при этом не удаляется.
 */
class TinyAsrDigestTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun knownVectorsMatch() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            TinyAsrDigest.sha256Hex("abc".toByteArray(Charsets.UTF_8)),
        )
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            TinyAsrDigest.sha256Hex(ByteArray(0)),
        )
    }

    @Test
    fun verifyAcceptsExpectedAndRejectsSubstituted() {
        val original = "модель".toByteArray(Charsets.UTF_8)
        val expected = TinyAsrDigest.sha256Hex(original)

        assertTrue(TinyAsrDigest.verify(original, expected))
        assertTrue(TinyAsrDigest.verify(original, expected.uppercase()))
        assertTrue(TinyAsrDigest.verify(original, "  " + expected + " "))
        assertFalse(TinyAsrDigest.verify("подмена".toByteArray(Charsets.UTF_8), expected))
        assertFalse(TinyAsrDigest.verify(original, "0".repeat(64)))
    }

    @Test
    fun substitutedFileIsRejectedAndKept() {
        val file = folder.newFile("model.tzf")
        val original = ByteArray(256) { it.toByte() }
        file.writeBytes(original)
        val expected = TinyAsrDigest.sha256Hex(original)

        assertTrue(TinyAsrDigest.verifyFile(file, expected))

        file.writeBytes(ByteArray(256) { (it + 1).toByte() })

        assertFalse(TinyAsrDigest.verifyFile(file, expected))
        assertTrue("файл не удаляется", file.isFile)
        assertEquals(256L, file.length())
    }

    @Test
    fun missingFileIsNotVerified() {
        val missing = File(folder.root, "нет.bin")

        assertNull(TinyAsrDigest.sha256Hex(missing))
        assertFalse(TinyAsrDigest.verifyFile(missing, "0".repeat(64)))
    }

    @Test
    fun manifestHashIsParsedWhenPresent() {
        val index = """
            [
              { "languages": ["ru"], "model": "https://host/models/ru.tzf.gz", "version": 10,
                "sha256": "AAbb" }
            ]
        """.trimIndent()

        val entries = TinyAsrModels.parse(index)

        assertEquals(1, entries.size)
        assertEquals("AAbb", entries[0].sha256)
        assertNull(TinyAsrModels.parse("[{\"languages\":[\"ru\"],\"model\":\"https://h/x.gz\",\"version\":10}]")[0].sha256)
    }
}