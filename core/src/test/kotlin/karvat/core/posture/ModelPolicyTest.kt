package karvat.core.posture

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ModelPolicyTest {

    @Test
    fun `null meta is refused as no trained model`() {
        val decision = ModelPolicy.evaluate(null)
        assertFalse(decision.allowLr)
        assertFalse(decision.reportLeftRight)
        assertEquals("No trained model yet", decision.reason)
    }

    @Test
    fun `invalid JSON meta is refused`() {
        val decision = ModelPolicy.evaluate(LrModelMeta(isValid = false))
        assertFalse(decision.allowLr)
        assertFalse(decision.reportLeftRight)
        assertEquals("Invalid model JSON", decision.reason)
    }

    @Test
    fun `synthetic model is refused`() {
        val decision = ModelPolicy.evaluate(validMeta(synthetic = true))
        assertFalse(decision.allowLr)
        assertFalse(decision.reportLeftRight)
        assertEquals("Synthetic model refused", decision.reason)
    }

    @Test
    fun `non-LOSO evaluation method is refused`() {
        val decision = ModelPolicy.evaluate(validMeta(method = "RANDOM_SPLIT"))
        assertFalse(decision.allowLr)
        assertFalse(decision.reportLeftRight)
        assertEquals("Evaluation method must be LOSO", decision.reason)
    }

    @Test
    fun `fewer than 4 subjects is refused with plain-English count`() {
        val decision = ModelPolicy.evaluate(validMeta(nSubjects = 3))
        assertFalse(decision.allowLr)
        assertFalse(decision.reportLeftRight)
        assertEquals("Only 3 people — need at least 4", decision.reason)
    }

    @Test
    fun `LR worse than Rules v0 is refused`() {
        val decision = ModelPolicy.evaluate(validMeta(lrMacroF1 = 0.81f, rulesMacroF1 = 0.84f))
        assertFalse(decision.allowLr)
        assertFalse(decision.reportLeftRight)
        assertEquals("LR did not beat Rules v0", decision.reason)
    }

    @Test
    fun `LR better than Rules with left-right 0_80 runs LR but uses SIDE`() {
        val decision = ModelPolicy.evaluate(
            validMeta(
                lrMacroF1 = 0.90f,
                rulesMacroF1 = 0.82f,
                lrBalancedAccLr = 0.80f
            )
        )
        assertTrue(decision.allowLr)
        assertFalse(decision.reportLeftRight)
        assertEquals("Left/right below 0.85 — using SIDE", decision.reason)
    }

    @Test
    fun `LR better than Rules with left-right 0_90 enables full left-right reporting`() {
        val decision = ModelPolicy.evaluate(
            validMeta(
                nSubjects = 6,
                lrMacroF1 = 0.92f,
                rulesMacroF1 = 0.82f,
                lrBalancedAccLr = 0.90f
            )
        )
        assertTrue(decision.allowLr)
        assertTrue(decision.reportLeftRight)
        assertEquals("Validated on 6 people (LOSO)", decision.reason)
    }

    private fun validMeta(
        method: String = "LOSO",
        nSubjects: Int = 5,
        lrMacroF1: Float = 0.90f,
        rulesMacroF1: Float = 0.80f,
        lrBalancedAccLr: Float = 0.90f,
        synthetic: Boolean = false
    ) = LrModelMeta(
        method = method,
        nSubjects = nSubjects,
        nRows = 1200,
        lrMacroF1 = lrMacroF1,
        rulesMacroF1 = rulesMacroF1,
        lrBalancedAccLr = lrBalancedAccLr,
        reportLeftRight = lrBalancedAccLr >= 0.85f,
        synthetic = synthetic,
        modelVersion = "lr_v1",
        isValid = true
    )
}
