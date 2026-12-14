// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.playback

import android.content.res.AssetManager
import com.mocharealm.foundation.audio.AudioEngine
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter

internal class AndroidStemInference private constructor(
    private val interpreter: Interpreter
) : AudioEngine.StemInference {
    private val inputs = arrayOfNulls<Any>(TENSOR_COUNT)
    private val outputs = HashMap<Int, Any>(TENSOR_COUNT)
    private val firstState = allocateStates()
    private val secondState = allocateStates()
    private var state = firstState

    init {
        require(interpreter.inputTensorCount == TENSOR_COUNT)
        require(interpreter.outputTensorCount == TENSOR_COUNT)
        require(interpreter.getInputTensor(0).shape().contentEquals(intArrayOf(1, 8, 4, 1024)))
        require(interpreter.getOutputTensor(0).shape().contentEquals(intArrayOf(1, 8, 16, 1024)))
        for (index in 0 until TENSOR_COUNT) {
            val input = interpreter.getInputTensor(index)
            val output = interpreter.getOutputTensor(index)
            require(input.dataType() == DataType.FLOAT32 && output.dataType() == DataType.FLOAT32)
            if (index != 0) require(input.shape().contentEquals(output.shape()))
        }
    }

    private fun allocateStates() =
        Array(TENSOR_COUNT - 1) { index ->
            ByteBuffer.allocateDirect(interpreter.getInputTensor(index + 1).numBytes())
                .order(ByteOrder.nativeOrder())
        }

    override fun infer(input: ByteBuffer, output: ByteBuffer, reset: Boolean): Boolean {
        if (reset) {
            state = firstState
            for (buffer in state) {
                buffer.clear()
                val floats = buffer.asFloatBuffer()
                while (floats.hasRemaining()) floats.put(0f)
            }
        }
        val next = if (state === firstState) secondState else firstState
        inputs[0] = input.order(ByteOrder.nativeOrder())
        outputs[0] = output.order(ByteOrder.nativeOrder())
        for (index in state.indices) {
            state[index].clear()
            next[index].clear()
            inputs[index + 1] = state[index]
            outputs[index + 1] = next[index]
        }
        interpreter.runForMultipleInputsOutputs(inputs, outputs)
        state = next
        return true
    }

    override fun close() = interpreter.close()

    companion object {
        private const val TENSOR_COUNT = 29

        fun open(file: File): AndroidStemInference {
            val model =
                file.inputStream().use { stream ->
                    stream.channel.map(FileChannel.MapMode.READ_ONLY, 0, stream.channel.size())
                }
            return open(model, 2)
        }

        fun open(assets: AssetManager): AndroidStemInference {
            val model = assets.openFd("automix/separator.tflite").use { asset ->
                asset.createInputStream().use { stream ->
                    stream.channel.map(FileChannel.MapMode.READ_ONLY, asset.startOffset, asset.length)
                }
            }
            return open(model, 1)
        }

        private fun open(model: ByteBuffer, threads: Int): AndroidStemInference {
            val interpreter = Interpreter(model, Interpreter.Options().setNumThreads(threads))
            return try {
                AndroidStemInference(interpreter)
            } catch (error: Exception) {
                interpreter.close()
                throw error
            }
        }
    }
}
