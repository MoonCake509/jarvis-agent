package net.jarvis.agent.voice.tinyasr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Блок 18, пункт 2: разбор models.json и правило версий из INTEGRATION.md. */
class TinyAsrModelsTest {

    private val index = """
        [
          { "languages": ["tinylid"], "model": "https://host/models/tinylid.bin.gz", "version": 10 },
          { "languages": ["silero-vad"], "model": "https://host/models/silero_vad.onnx.gz", "version": 10 },
          { "languages": ["en", "ru", "uk"], "model": "https://host/models/en-ru-uk.tzf.gz", "version": 10 },
          { "languages": ["uk"], "model": "https://host/models/uk.tzf.gz", "version": 11 }
        ]
    """.trimIndent()

    @Test
    fun parsesEntriesAndFileNames() {
        val entries = TinyAsrModels.parse(index)

        assertEquals(4, entries.size)
        assertEquals(listOf("en", "ru", "uk"), entries[2].languages)
        assertEquals("en-ru-uk.tzf", entries[2].fileName)
        assertEquals(10, entries[2].version)
    }

    @Test
    fun garbageGivesEmptyList() {
        assertTrue(TinyAsrModels.parse("не json").isEmpty())
        assertTrue(TinyAsrModels.parse("{}").isEmpty())
    }

    @Test
    fun newerEntriesAreIgnored() {
        val resolved = TinyAsrModels.resolve(TinyAsrModels.parse(index), libVersion = 10)

        assertEquals("en-ru-uk.tzf", resolved["uk"]!!.fileName)
        assertEquals("en-ru-uk.tzf", resolved["ru"]!!.fileName)
    }

    @Test
    fun newerLibraryTakesNewerFile() {
        val resolved = TinyAsrModels.resolve(TinyAsrModels.parse(index), libVersion = 11)

        assertEquals("uk.tzf", resolved["uk"]!!.fileName)
        assertEquals("en-ru-uk.tzf", resolved["ru"]!!.fileName)
    }

    @Test
    fun firstEntryWinsOnSameVersion() {
        val entries = listOf(
            TinyAsrModelEntry(listOf("ru"), "https://host/first.tzf.gz", 10),
            TinyAsrModelEntry(listOf("ru"), "https://host/second.tzf.gz", 10),
        )

        assertEquals("first.tzf", TinyAsrModels.resolve(entries, 10)["ru"]!!.fileName)
    }

    @Test
    fun codesAreComparedCaseAndSeparatorInsensitive() {
        val entries = listOf(TinyAsrModelEntry(listOf("uz-Latn", "uz_Cyrl"), "https://host/uz.tzf.gz", 10))

        val resolved = TinyAsrModels.resolve(entries, 10)

        assertTrue(resolved.containsKey("uz-latn"))
        assertTrue(resolved.containsKey("uz-cyrl"))
        assertEquals("uz", TinyAsrModels.baseLanguage("uz_Cyrl"))
    }

    @Test
    fun helpersAreNotSpeechLanguages() {
        val resolved = TinyAsrModels.resolve(TinyAsrModels.parse(index), 10)

        val languages = TinyAsrModels.speechLanguages(resolved)

        assertFalse(languages.contains("tinylid"))
        assertFalse(languages.contains("silero-vad"))
        assertTrue(languages.contains("ru"))
    }
}
