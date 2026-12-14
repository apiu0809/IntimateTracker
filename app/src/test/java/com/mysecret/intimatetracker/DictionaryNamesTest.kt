package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.domain.dictionaryNameKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class DictionaryNamesTest {

    @Test
    fun `name key trims and lowercases latin letters`() {
        assertEquals("bdsm", dictionaryNameKey("  BDSM  "))
        assertEquals("bdsm", dictionaryNameKey("bdsm"))
    }

    @Test
    fun `chinese names are unaffected by case folding`() {
        assertEquals("卧室", dictionaryNameKey(" 卧室 "))
        assertEquals("69式", dictionaryNameKey("69式"))
    }

    @Test
    fun `different names keep different keys`() {
        assertNotEquals(dictionaryNameKey("卧室"), dictionaryNameKey("客厅"))
    }
}
