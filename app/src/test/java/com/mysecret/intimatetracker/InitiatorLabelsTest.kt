package com.mysecret.intimatetracker

import com.mysecret.intimatetracker.data.repo.INITIATOR_LABELS
import com.mysecret.intimatetracker.domain.model.Initiator
import org.junit.Assert.assertEquals
import org.junit.Test

class InitiatorLabelsTest {

    @Test
    fun `every initiator has a stats label`() {
        assertEquals(
            "新增主动方枚举值时必须同步 StatsRepository 的标签，否则该值会从主动方统计里静默消失",
            Initiator.entries.map { it.name }.toSet(),
            INITIATOR_LABELS.keys,
        )
    }
}
