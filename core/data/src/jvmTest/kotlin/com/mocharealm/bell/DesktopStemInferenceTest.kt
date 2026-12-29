// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.data.playback.DesktopStemInference
import com.sun.jna.Memory
import java.io.File
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Assume.assumeTrue

class DesktopStemInferenceTest {
    @Test fun missingLfsAndInvalidAssetsAreDistinguished() {
        assertEquals(DesktopStemInference.Failure.MissingModel, DesktopStemInference.modelFailure(null))
        assertEquals(DesktopStemInference.Failure.LfsPointer, DesktopStemInference.modelFailure(
            "version https://git-lfs.github.com/spec/v1\noid sha256:example\nsize 2000\n".encodeToByteArray(),
        ))
        assertEquals(DesktopStemInference.Failure.InvalidModel,
            DesktopStemInference.modelFailure("not a model".encodeToByteArray()))
        assertNull(DesktopStemInference.loadRuntime(listOf("no-such-test-runtime-for-bell")))
    }

    @Test fun sameAndroidModelInvokesTheDesktopInterpreterAndResetsItsState() {
        val path = System.getenv("BELL_TEST_SEPARATOR_LIBRARY")?.let(::File)
        assumeTrue("Set BELL_TEST_SEPARATOR_LIBRARY to the C Interpreter shared library", path?.isFile == true)
        val bytes = assertNotNull(javaClass.getResourceAsStream("/automix/separator.tflite"))
            .use { it.readBytes() }
        assertNull(DesktopStemInference.modelFailure(bytes), "git lfs pull the real separator")
        val runtime = assertNotNull(DesktopStemInference.loadRuntime(
            listOf("no-such-test-runtime-for-bell", requireNotNull(path).absolutePath)
        ))
        val model = assertNotNull(DesktopStemInference.open(runtime, bytes))
        try {
            val inputCount = 8 * 4 * 1024
            val outputCount = inputCount * 4
            Memory(inputCount * 4L).use { input ->
                Memory(outputCount * 4L).use { output ->
                    val values = FloatArray(inputCount) { sin(it * 0.01f) * 0.04f }
                    input.write(0, values, 0, values.size)
                    assertEquals(1.toByte(), model.infer.invoke(null, input, output, 1))
                    val first = output.getFloatArray(0, outputCount)
                    assertTrue(model.invokedSuccessfully)
                    assertTrue(first.all { it.isFinite() })
                    assertTrue(first.any { it != 0f })
                    assertEquals(1.toByte(), model.infer.invoke(null, input, output, 0))
                    assertEquals(1.toByte(), model.infer.invoke(null, input, output, 1))
                    assertContentEquals(first, output.getFloatArray(0, outputCount))
                }
            }
        } finally {
            model.release()
        }
    }
}
