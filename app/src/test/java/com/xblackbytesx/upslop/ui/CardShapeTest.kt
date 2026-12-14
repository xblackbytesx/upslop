// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui

import com.xblackbytesx.upslop.data.CardMediaShape
import com.xblackbytesx.upslop.data.Settings
import com.xblackbytesx.upslop.data.SettingsStore
import com.xblackbytesx.upslop.ui.post.cardAspect
import com.xblackbytesx.upslop.ui.post.mediaAspect
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 25: card media presets; decision 26: full screen by default. */
class CardShapeTest {
    private val tall = cardAspect(9f / 16f) // a phone video, clamped to 4:5
    private val wide = cardAspect(21f / 9f)

    @Test fun `natural keeps the shape within the card limits`() {
        assertEquals(0.8f, mediaAspect(tall, CardMediaShape.NATURAL, 0.8f), 0.001f)
        assertEquals(21f / 9f, mediaAspect(wide, CardMediaShape.NATURAL, 0.8f), 0.001f)
    }

    @Test fun `capped never lets media be taller than wide`() {
        assertEquals(1f, mediaAspect(tall, CardMediaShape.CAPPED, 0.8f), 0.001f)
        assertEquals(21f / 9f, mediaAspect(wide, CardMediaShape.CAPPED, 0.8f), 0.001f)
        // A link preview's own floor still wins when it is wider.
        assertEquals(1.4f, mediaAspect(1.2f, CardMediaShape.CAPPED, 1.4f), 0.001f)
    }

    @Test fun `equal gives every card the same shape`() {
        listOf(tall, 1f, wide).forEach { assertEquals(4f / 3f, mediaAspect(it, CardMediaShape.EQUAL, 0.8f), 0.001f) }
    }

    @Test fun `every preset stays inside the card limits`() {
        for (shape in CardMediaShape.entries) for (a in listOf(0.3f, 0.8f, 1f, 1.91f, 3f)) {
            val r = mediaAspect(cardAspect(a), shape, 0.8f)
            assertTrue("$shape $a -> $r", r in 0.8f..2.4f)
        }
    }

    @Test fun `full screen is on and pictures natural for settings saved before them`() {
        val dir = Files.createTempDirectory("upslop-settings").toFile()
        try {
            File(dir, "settings.json").writeText("""{"trueBlack":true}""")
            val loaded = SettingsStore(dir).current
            assertEquals(Settings(trueBlack = true), loaded)
            assertTrue(loaded.fullScreen)
            assertEquals(CardMediaShape.NATURAL, loaded.cardMedia)
        } finally {
            dir.deleteRecursively()
        }
    }
}
