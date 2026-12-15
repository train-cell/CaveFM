package com.cavefm.telemetry

import com.cavefm.data.db.BreakEvent
import com.cavefm.radio.PipelineStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PipelineUiTest {
    @Test fun obsoleteTimingCannotOverwriteNewBreakAndCachedClipsSkipModels() {
        val collector = TelemetryCollector()
        val old = BreakEvent("old", 100, "planned", false, "TRACK_BRIDGE")
        collector.recordAttempt(old)
        collector.recordStage("old", PipelineStage.VOICE, "llm", 1350)
        assertEquals(1350L, collector.pipeline.value.scriptMs)
        val fresh = old.copy(breakId = "new")
        collector.recordAttempt(fresh)
        collector.recordStage("old", PipelineStage.DSP, "tts", 3030)
        assertEquals(PipelineStage.SCRIPT, collector.pipeline.value.stage)
        assertNull(collector.pipeline.value.voiceMs)
        collector.recordAttempt(fresh.copy(status = "playing", source = "cache"))
        assertEquals(true, collector.pipeline.value.isPrebuilt)
        assertNull(collector.pipeline.value.scriptMs)
        collector.recordAttempt(fresh.copy(status = "aired", source = "cache"))
        assertEquals(PipelineStage.DONE, collector.pipeline.value.stage)
    }
}
