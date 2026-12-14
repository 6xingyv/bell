// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.playback

import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure

internal interface LiteRt : Library {
    fun TfLiteModelCreate(data: Pointer, size: Long): Pointer?
    fun TfLiteModelDelete(model: Pointer)
    fun TfLiteInterpreterOptionsCreate(): Pointer
    fun TfLiteInterpreterOptionsSetNumThreads(options: Pointer, count: Int)
    fun TfLiteInterpreterOptionsDelete(options: Pointer)
    fun TfLiteInterpreterCreate(model: Pointer, options: Pointer): Pointer?
    fun TfLiteInterpreterDelete(interpreter: Pointer)
    fun TfLiteInterpreterAllocateTensors(interpreter: Pointer): Int
    fun TfLiteInterpreterGetInputTensorCount(interpreter: Pointer): Int
    fun TfLiteInterpreterGetOutputTensorCount(interpreter: Pointer): Int
    fun TfLiteInterpreterGetInputTensor(interpreter: Pointer, index: Int): Pointer
    fun TfLiteInterpreterGetOutputTensor(interpreter: Pointer, index: Int): Pointer
    fun TfLiteInterpreterInvoke(interpreter: Pointer): Int
    fun TfLiteTensorByteSize(tensor: Pointer): Long
    fun TfLiteTensorData(tensor: Pointer): Pointer
    fun TfLiteTensorCopyFromBuffer(tensor: Pointer, data: Pointer, size: Long): Int
    fun TfLiteTensorCopyToBuffer(tensor: Pointer, data: Pointer, size: Long): Int
}

@Structure.FieldOrder("context", "infer", "close")
internal class DesktopStemInference private constructor(
    private val runtime: LiteRt,
    private val data: Memory,
    private val model: Pointer,
    private val interpreter: Pointer,
) : Structure() {
    fun interface Infer : Callback {
        fun invoke(context: Pointer?, input: Pointer, output: Pointer, reset: Byte): Byte
    }

    fun interface Close : Callback {
        fun invoke(context: Pointer?)
    }

    @JvmField var context: Pointer? = null
    @JvmField var infer = Infer { _, input, output, reset -> infer(input, output, reset != 0.toByte()) }
    @JvmField var close = Close { release() }

    private val inputs = Array(TENSOR_COUNT) { runtime.TfLiteInterpreterGetInputTensor(interpreter, it) }
    private val outputs = Array(TENSOR_COUNT) { runtime.TfLiteInterpreterGetOutputTensor(interpreter, it) }
    private val sizes = LongArray(TENSOR_COUNT) { runtime.TfLiteTensorByteSize(inputs[it]) }
    private var hasState = false

    init {
        require(sizes[0] == INPUT_BYTES && runtime.TfLiteTensorByteSize(outputs[0]) == OUTPUT_BYTES)
        require((1 until TENSOR_COUNT).all { sizes[it] == runtime.TfLiteTensorByteSize(outputs[it]) })
    }

    fun retain() {
        live.add(this)
    }

    private fun infer(input: Pointer, output: Pointer, reset: Boolean): Byte {
        if (runtime.TfLiteTensorCopyFromBuffer(inputs[0], input, INPUT_BYTES) != 0) return 0
        for (index in 1 until TENSOR_COUNT) {
            if (reset || !hasState) runtime.TfLiteTensorData(inputs[index]).clear(sizes[index])
            else if (runtime.TfLiteTensorCopyFromBuffer(
                inputs[index], runtime.TfLiteTensorData(outputs[index]), sizes[index],
            ) != 0) return 0
        }
        hasState = runtime.TfLiteInterpreterInvoke(interpreter) == 0
        return if (hasState && runtime.TfLiteTensorCopyToBuffer(outputs[0], output, OUTPUT_BYTES) == 0) 1 else 0
    }

    fun release() {
        runtime.TfLiteInterpreterDelete(interpreter)
        runtime.TfLiteModelDelete(model)
        data.close()
        live.remove(this)
    }

    companion object {
        private const val TENSOR_COUNT = 29
        private const val INPUT_BYTES = 4L * 8 * 4 * 1024
        private const val OUTPUT_BYTES = INPUT_BYTES * 4
        private val live = java.util.concurrent.ConcurrentHashMap.newKeySet<DesktopStemInference>()
        private val runtime by lazy {
            sequenceOf(System.getenv("BELL_LITERT_LIBRARY"), "libLiteRt", "LiteRt", "tensorflowlite_c")
                .filterNotNull().mapNotNull { name ->
                    try { Native.load(name, LiteRt::class.java) } catch (_: UnsatisfiedLinkError) { null }
                }.firstOrNull()
        }

        fun open(): DesktopStemInference? {
            val rt = runtime ?: return null
            val bytes = DesktopStemInference::class.java.getResourceAsStream("/automix/separator.tflite")
                ?.use { it.readBytes() } ?: return null
            val data = Memory(bytes.size.toLong())
            data.write(0, bytes, 0, bytes.size)
            val model = rt.TfLiteModelCreate(data, bytes.size.toLong())
            if (model == null) {
                data.close()
                return null
            }
            val options = rt.TfLiteInterpreterOptionsCreate()
            val interpreter = try {
                rt.TfLiteInterpreterOptionsSetNumThreads(options, 1)
                rt.TfLiteInterpreterCreate(model, options)
            } finally {
                rt.TfLiteInterpreterOptionsDelete(options)
            }
            try {
                if (interpreter != null && rt.TfLiteInterpreterAllocateTensors(interpreter) == 0 &&
                    rt.TfLiteInterpreterGetInputTensorCount(interpreter) == TENSOR_COUNT &&
                    rt.TfLiteInterpreterGetOutputTensorCount(interpreter) == TENSOR_COUNT
                ) return DesktopStemInference(rt, data, model, interpreter)
            } catch (_: IllegalArgumentException) {
                // An incompatible model leaves stereo AutoMix available.
            }
            if (interpreter != null) rt.TfLiteInterpreterDelete(interpreter)
            rt.TfLiteModelDelete(model)
            data.close()
            return null
        }
    }
}
