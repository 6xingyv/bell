// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.playback

import com.mocharealm.bell.data.platform.DesktopNativeLibraries
import com.sun.jna.Callback
import com.sun.jna.CallbackThreadInitializer
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.Structure
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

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
    fun TfLiteTensorType(tensor: Pointer): Int
    fun TfLiteTensorNumDims(tensor: Pointer): Int
    fun TfLiteTensorDim(tensor: Pointer, dim: Int): Int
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
    private val released = AtomicBoolean()
    @Volatile var invokedSuccessfully = false
        private set
    // The native inference worker publishes only its first failure. It does not write
    // diagnostic logs or include PCM/tensor contents on the hot path.
    @Volatile var firstFailure: CallbackFailure? = null
        private set

    enum class CallbackFailure { CopyInput, RestoreState, Invoke, CopyOutput }

    private fun failed(at: CallbackFailure): Byte {
        if (firstFailure == null) firstFailure = at
        return 0
    }

    fun diagnosticState(): String =
        firstFailure?.name ?: if (invokedSuccessfully) "invoked" else "waiting"

    private fun shape(tensor: Pointer): IntArray =
        IntArray(runtime.TfLiteTensorNumDims(tensor)) { runtime.TfLiteTensorDim(tensor, it) }

    init {
        require(sizes[0] == INPUT_BYTES && runtime.TfLiteTensorByteSize(outputs[0]) == OUTPUT_BYTES)
        require(shape(inputs[0]).contentEquals(intArrayOf(1, 8, 4, 1024)))
        require(shape(outputs[0]).contentEquals(intArrayOf(1, 8, 16, 1024)))
        require((0 until TENSOR_COUNT).all {
            runtime.TfLiteTensorType(inputs[it]) == FLOAT32 && runtime.TfLiteTensorType(outputs[it]) == FLOAT32
        })
        require((1 until TENSOR_COUNT).all {
            sizes[it] == runtime.TfLiteTensorByteSize(outputs[it]) &&
                shape(inputs[it]).contentEquals(shape(outputs[it]))
        })
        Native.setCallbackThreadInitializer(infer, stemThreadInitializer)
    }

    fun retain() {
        live.add(this)
    }

    private fun infer(input: Pointer, output: Pointer, reset: Boolean): Byte {
        if (runtime.TfLiteTensorCopyFromBuffer(inputs[0], input, INPUT_BYTES) != 0)
            return failed(CallbackFailure.CopyInput)
        for (index in 1 until TENSOR_COUNT) {
            if (reset || !hasState) runtime.TfLiteTensorData(inputs[index]).clear(sizes[index])
            else if (runtime.TfLiteTensorCopyFromBuffer(
                inputs[index], runtime.TfLiteTensorData(outputs[index]), sizes[index],
            ) != 0) return failed(CallbackFailure.RestoreState)
        }
        hasState = runtime.TfLiteInterpreterInvoke(interpreter) == 0
        if (!hasState) return failed(CallbackFailure.Invoke)
        if (runtime.TfLiteTensorCopyToBuffer(outputs[0], output, OUTPUT_BYTES) != 0)
            return failed(CallbackFailure.CopyOutput)
        if (!invokedSuccessfully) invokedSuccessfully = true
        return 1
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        runtime.TfLiteInterpreterDelete(interpreter)
        runtime.TfLiteModelDelete(model)
        data.close()
        live.remove(this)
    }

    enum class Failure { MissingModel, LfsPointer, InvalidModel, MissingRuntime, UnsupportedModel }

    sealed interface OpenResult {
        data class Ready(val model: DesktopStemInference) : OpenResult
        data class Unavailable(val failure: Failure) : OpenResult
    }

    companion object {
        private const val TENSOR_COUNT = 29
        private const val FLOAT32 = 1 // TfLiteFloat32
        private const val INPUT_BYTES = 4L * 8 * 4 * 1024
        private const val OUTPUT_BYTES = INPUT_BYTES * 4
        private val stemThreadInitializer = CallbackThreadInitializer(true, false, "foundation-audio-stem")
        private val live = java.util.concurrent.ConcurrentHashMap.newKeySet<DesktopStemInference>()
        private val source by lazy {
            DesktopStemInference::class.java.getResourceAsStream("/automix/separator.tflite")
                ?.use { it.readBytes() }
        }
        private val runtime by lazy { loadRuntime(runtimeCandidates()) }

        private fun runtimeCandidates(): List<String> = buildList {
            val explicit = System.getenv("BELL_LITERT_LIBRARY")?.takeIf(String::isNotBlank)
            if (explicit != null && (!Platform.isWindows() || File(explicit).isAbsolute))
                add(explicit)
            if (Platform.isWindows()) {
                val outputDir = runCatching { DesktopNativeLibraries.foundationTarget() }
                    .getOrNull()?.let(::File)?.parentFile
                outputDir?.resolve("tensorflowlite_c.dll")?.takeIf(File::isFile)?.let { add(it.path) }
            } else {
                add("tensorflowlite_c")
                add("libLiteRt")
                add("LiteRt")
            }
        }

        internal fun modelFailure(bytes: ByteArray?): Failure? = when {
            bytes == null -> Failure.MissingModel
            bytes.size < 256 && bytes.decodeToString().startsWith("version https://git-lfs.github.com/spec/v1") ->
                Failure.LfsPointer
            bytes.size < 8 || bytes.decodeToString(4, 8) != "TFL3" -> Failure.InvalidModel
            else -> null
        }

        internal fun loadRuntime(candidates: List<String>): LiteRt? =
            candidates.firstNotNullOfOrNull { name ->
                try {
                    // LiteRT 2 libLiteRt binaries can expose only the CompiledModel API.
                    // Do not accept a library unless it actually implements this interpreter ABI.
                    val options = DesktopNativeLibraries.loadOptions(name)
                    val library = NativeLibrary.getInstance(name, options)
                    for (method in LiteRt::class.java.declaredMethods) library.getFunction(method.name)
                    Native.load(name, LiteRt::class.java, options)
                } catch (_: LinkageError) {
                    null
                }
            }

        fun open(): OpenResult {
            val bytes = source
            modelFailure(bytes)?.let { return OpenResult.Unavailable(it) }
            val rt = runtime ?: return OpenResult.Unavailable(Failure.MissingRuntime)
            val model = open(rt, checkNotNull(bytes))
                ?: return OpenResult.Unavailable(Failure.UnsupportedModel)
            return OpenResult.Ready(model)
        }

        internal fun open(rt: LiteRt, bytes: ByteArray): DesktopStemInference? {
            val data = Memory(bytes.size.toLong())
            var model: Pointer? = null
            var interpreter: Pointer? = null
            var accepted = false
            try {
                data.write(0, bytes, 0, bytes.size)
                model = rt.TfLiteModelCreate(data, bytes.size.toLong()) ?: return null
                val options = rt.TfLiteInterpreterOptionsCreate()
                interpreter = try {
                    rt.TfLiteInterpreterOptionsSetNumThreads(options, 1)
                    rt.TfLiteInterpreterCreate(model, options)
                } finally {
                    rt.TfLiteInterpreterOptionsDelete(options)
                }
                if (interpreter == null || rt.TfLiteInterpreterAllocateTensors(interpreter) != 0 ||
                    rt.TfLiteInterpreterGetInputTensorCount(interpreter) != TENSOR_COUNT ||
                    rt.TfLiteInterpreterGetOutputTensorCount(interpreter) != TENSOR_COUNT
                ) return null
                return DesktopStemInference(rt, data, model, interpreter).also { accepted = true }
            } catch (_: IllegalArgumentException) {
                // A different model's shape or dtype cannot safely back the native callbacks.
                return null
            } finally {
                if (!accepted) {
                    interpreter?.let(rt::TfLiteInterpreterDelete)
                    model?.let(rt::TfLiteModelDelete)
                    data.close()
                }
            }
        }
    }
}
