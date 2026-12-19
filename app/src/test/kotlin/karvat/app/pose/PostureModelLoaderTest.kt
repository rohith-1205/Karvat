package karvat.app.pose

import karvat.core.posture.LrClassifier
import karvat.core.posture.RuleClassifier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PostureModelLoaderTest {

    @Test
    fun `missing or malformed model falls back to Rules v0 with policy reason`() {
        val missing = PostureModelLoader.parseProductionModelJson(null)
        assertNull(missing.model)
        assertEquals(PostureModelChoice.RULES_V0, missing.defaultChoice)
        assertEquals("No trained model yet", missing.warningMessage)
        assertTrue(PostureModelLoader.classifierFor(PostureModelChoice.LR_V1, missing) is RuleClassifier)

        val malformed = PostureModelLoader.parseProductionModelJson("{not valid json")
        assertNull(malformed.model)
        assertEquals(PostureModelChoice.RULES_V0, malformed.defaultChoice)
        assertEquals("Invalid model JSON", malformed.warningMessage)
    }

    @Test
    fun `model marked synthetic true is refused and falls back to Rules v0 with warning`() {
        val syntheticJson = loadSyntheticModelJson(syntheticFlag = true)
        val result = PostureModelLoader.parseProductionModelJson(syntheticJson)

        assertNull(result.model)
        assertEquals(PostureModelChoice.RULES_V0, result.defaultChoice)
        assertEquals("Synthetic model refused", result.warningMessage)
        assertTrue(PostureModelLoader.classifierFor(PostureModelChoice.LR_V1, result) is RuleClassifier)
    }

    @Test
    fun `non-synthetic valid model passes policy and returns LrClassifier when selected`() {
        val prodJson = loadSyntheticModelJson(syntheticFlag = false)
        val result = PostureModelLoader.parseProductionModelJson(prodJson)

        assertNotNull(result.model)
        assertNull(result.warningMessage)
        assertEquals(PostureModelChoice.LR_V1, result.defaultChoice)
        assertTrue(PostureModelLoader.classifierFor(PostureModelChoice.LR_V1, result) is LrClassifier)
        assertTrue(PostureModelLoader.classifierFor(PostureModelChoice.RULES_V0, result) is RuleClassifier)
    }

    @Test
    fun `model selector enforces policy in release and allows experimental force in debug`() {
        val threeSubjectsJson = loadSyntheticModelJson(syntheticFlag = false)
            .replace("\"n_subjects\": 4", "\"n_subjects\": 3")
        val loaded = PostureModelLoader.parseProductionModelJson(threeSubjectsJson)

        val releaseSelection = ModelSelector.select(
            loaded = loaded,
            requestedChoice = PostureModelChoice.LR_V1,
            forceLrInDebug = true,
            isDebugBuild = false
        )
        assertEquals(PostureModelChoice.RULES_V0, releaseSelection.choice)
        assertTrue(releaseSelection.classifier is RuleClassifier)
        assertFalse(releaseSelection.isExperimental)
        assertEquals("Only 3 people — need at least 4", releaseSelection.reason)

        val debugSelection = ModelSelector.select(
            loaded = loaded,
            requestedChoice = PostureModelChoice.LR_V1,
            forceLrInDebug = true,
            isDebugBuild = true
        )
        assertEquals(PostureModelChoice.LR_V1, debugSelection.choice)
        assertTrue(debugSelection.classifier is LrClassifier)
        assertTrue(debugSelection.isExperimental)
    }

    private fun loadSyntheticModelJson(syntheticFlag: Boolean): String {
        val raw = javaClass.getResourceAsStream("/synthetic/posture_lr_synthetic.json")
            ?.bufferedReader(Charsets.UTF_8)
            ?.use { it.readText() }
            ?: error("Missing /synthetic/posture_lr_synthetic.json in test classpath")
        return if (syntheticFlag) {
            raw
        } else {
            raw.replace("\"synthetic\": true", "\"synthetic\": false")
        }
    }
}
