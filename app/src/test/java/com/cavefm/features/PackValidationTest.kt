package com.cavefm.features

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class PackValidationTest {
    @Test fun bundledPacksHaveValidSchedulesAndUnsupportedSchemasFail() {
        val dir = listOf(File("../station-packs"), File("station-packs")).first { it.exists() }
        val packs = dir.listFiles()!!.filter { it.extension == "json" }.map { requireNotNull(StationPackManager.decode(it.readText())) }
        assertEquals(4, packs.size)
        for (pack in packs) {
            assertEquals(pack, StationPackManager.decode(StationPackManager.encode(pack)))
            assertNull(StationPackManager.decode(StationPackManager.encode(pack.copy(schemaVersion = 2))))
            assertNull(StationPackManager.decode(StationPackManager.encode(pack.copy(personas = pack.personas + pack.personas.first()))))
        }
    }
}
