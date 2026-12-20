package org.viosonlee.piweb

import org.junit.Assert.assertEquals
import org.junit.Test
import org.viosonlee.piweb.api.ModelInfo
import org.viosonlee.piweb.ui.filterModels

class ModelPickerSearchTest {
    private val models = listOf(
        ModelInfo("anthropic", "claude-sonnet", "Claude Sonnet", 200_000),
        ModelInfo("openai", "gpt-6", "GPT 6", 128_000),
    )

    @Test fun filtersByProviderModelIdLabelAndKeyIgnoringCase() {
        assertEquals(listOf(models[0]), filterModels(models, "anthropic"))
        assertEquals(listOf(models[0]), filterModels(models, "claude-sonnet"))
        assertEquals(listOf(models[0]), filterModels(models, "CLAUDE SONNET"))
        assertEquals(listOf(models[1]), filterModels(models, "openai/gpt-6"))
    }

    @Test fun emptyQueryRestoresAllModelsAndUnknownQueryIsEmpty() {
        assertEquals(models, filterModels(models, ""))
        assertEquals(emptyList<ModelInfo>(), filterModels(models, "no-match"))
    }
}
