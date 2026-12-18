package karvat.core.posture

import karvat.core.model.Posture
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class ParityTest {

    @Test
    fun `kotlin LrClassifier probabilities match python export within 1e-4`() {
        verifyParity(
            modelJson = readResource("/synthetic/posture_lr_synthetic.json"),
            parityCsv = readResource("/synthetic/parity_cases_synthetic.csv"),
            allowSynthetic = true
        )

        // When real volunteer data has been trained via ml/run_real.sh, verify production parity too.
        val realCsvStream = javaClass.getResourceAsStream("/parity_cases.csv")
        if (realCsvStream != null) {
            val realCsv = realCsvStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val assetJsonFile = listOf(
                File("app/src/main/assets/posture_lr.json"),
                File("../app/src/main/assets/posture_lr.json")
            ).firstOrNull { it.isFile }
                ?: error("Found /parity_cases.csv but missing app/src/main/assets/posture_lr.json")
            verifyParity(
                modelJson = assetJsonFile.readText(Charsets.UTF_8),
                parityCsv = realCsv,
                allowSynthetic = false
            )
        }
    }

    private fun verifyParity(
        modelJson: String,
        parityCsv: String,
        allowSynthetic: Boolean
    ) {
        val model = LrModel.fromJson(modelJson, allowSynthetic = allowSynthetic)
        val classifier = LrClassifier(model)

        val csvLines = parityCsv
            .lineSequence()
            .filter { it.isNotBlank() }
            .toList()
        assertTrue(csvLines.size > 1, "Expected parity_cases CSV to have data rows")

        val header = csvLines.first().split(",")
        val expectedHeader = (1..12).map { "f$it" } + model.classes.map { "p_${it.name}" }
        assertEquals(expectedHeader, header)

        var checkedRows = 0
        for (line in csvLines.drop(1)) {
            val cols = line.split(",")
            val rawFeatures = FloatArray(12) { idx -> cols[idx].toFloat() }
            val probs = classifier.probabilitiesFromRaw(rawFeatures, model.trainedSideSign)

            for (cIdx in model.classes.indices) {
                val cls = model.classes[cIdx]
                val expectedProb = cols[12 + cIdx].toFloat()
                val actualProb = probs.getValue(cls)
                assertEquals(
                    expectedProb,
                    actualProb,
                    1e-4f,
                    "Parity mismatch on row $checkedRows for class $cls"
                )
            }
            checkedRows++
        }
        assertEquals(200, checkedRows)
    }

    @Test
    fun `LrModel refuses synthetic model json by default`() {
        val syntheticJson = readResource("/synthetic/posture_lr_synthetic.json")
        assertThrows(SyntheticModelException::class.java) {
            LrModel.fromJson(syntheticJson)
        }
    }

    @Test
    fun `LrModel validates feature count and class names`() {
        val validJson = readResource("/synthetic/posture_lr_synthetic.json")
        val wrongFeaturesJson = validJson.replace("\"f12\"", "\"f12_bad\"")
        assertThrows(IllegalArgumentException::class.java) {
            LrModel.fromJson(wrongFeaturesJson, allowSynthetic = true)
        }

        val wrongClassesJson = validJson.replace("\"RIGHT_SIDE\"", "\"UNKNOWN_CLASS\"")
        assertThrows(IllegalArgumentException::class.java) {
            LrModel.fromJson(wrongClassesJson, allowSynthetic = true)
        }
    }

    @Test
    fun `LrClassifier flips left and right on sideSign change and merges SIDE when reportLeftRight is false`() {
        val model = LrModel.fromJson(readResource("/synthetic/posture_lr_synthetic.json"), allowSynthetic = true)
        val classifier = LrClassifier(model)

        val leftSideFeatures = Features(
            shoulderWidth = 0.28f,
            hipWidth = 0.24f,
            noseOffset = 0.21f,
            earVisDiff = 0.28f,
            eyeVisDiff = 0.20f,
            shoulderVisDiff = 0.16f,
            hipVisDiff = 0.12f,
            shoulderOrder = 0.14f,
            hipOrder = 0.11f,
            coreVis = 0.85f,
            faceVis = 0.82f,
            torsoAngleDeg = 90f,
            torsoLen = 0.36f
        )

        val (lrNormal, confNormal) = classifier.classify(
            leftSideFeatures,
            CameraConfig(sideSign = model.trainedSideSign, reportLeftRight = true)
        )
        val (lrFlipped, _) = classifier.classify(
            leftSideFeatures,
            CameraConfig(sideSign = -model.trainedSideSign, reportLeftRight = true)
        )
        val (mergedSide, confMerged) = classifier.classify(
            leftSideFeatures,
            CameraConfig(sideSign = model.trainedSideSign, reportLeftRight = false)
        )

        assertEquals(Posture.LEFT_SIDE, lrNormal)
        assertTrue(confNormal > 0.70f)
        assertEquals(Posture.RIGHT_SIDE, lrFlipped)
        assertEquals(Posture.SIDE, mergedSide)
        assertTrue(confMerged >= confNormal)
    }

    private fun readResource(path: String): String {
        val stream = javaClass.getResourceAsStream(path)
            ?: error("Missing test resource: $path")
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }
}
