package karvat.app.pose

import karvat.core.posture.LrClassifier
import karvat.core.posture.RuleClassifier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PostureModelLoaderTest {

    @Test
    fun `missing or malformed model falls back to Rules v0 with warning`() {
        val missing = PostureModelLoader.parseProductionModelJson(null)
        assertNull(missing.model)
        assertEquals(PostureModelChoice.RULES_V0, missing.defaultChoice)
        assertNotNull(missing.warningMessage)
        assertTrue(PostureModelLoader.classifierFor(PostureModelChoice.LR_V1, missing) is RuleClassifier)

        val malformed = PostureModelLoader.parseProductionModelJson("{not valid json")
        assertNull(malformed.model)
        assertEquals(PostureModelChoice.RULES_V0, malformed.defaultChoice)
        assertNotNull(malformed.warningMessage)
    }

    @Test
    fun `model marked synthetic true is refused and falls back to Rules v0 with warning`() {
        val syntheticJson = loadSyntheticModelJson(syntheticFlag = true)
        val result = PostureModelLoader.parseProductionModelJson(syntheticJson)

        assertNull(result.model)
        assertEquals(PostureModelChoice.RULES_V0, result.defaultChoice)
        assertNotNull(result.warningMessage)
        assertTrue(result.warningMessage!!.contains("Synthetic", ignoreCase = true))
        assertTrue(PostureModelLoader.classifierFor(PostureModelChoice.LR_V1, result) is RuleClassifier)
    }

    @Test
    fun `non-synthetic valid model loads LrModel and returns LrClassifier when selected`() {
        val prodJson = loadSyntheticModelJson(syntheticFlag = false)
        val result = PostureModelLoader.parseProductionModelJson(prodJson)

        assertNotNull(result.model)
        assertNull(result.warningMessage)
        assertEquals(PostureModelChoice.LR_V1, result.defaultChoice)
        assertTrue(PostureModelLoader.classifierFor(PostureModelChoice.LR_V1, result) is LrClassifier)
        assertTrue(PostureModelLoader.classifierFor(PostureModelChoice.RULES_V0, result) is RuleClassifier)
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
