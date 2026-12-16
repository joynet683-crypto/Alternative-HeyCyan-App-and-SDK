package com.fersaiyan.cyanbridge.llama

/**
 * 제미나이 포켓 (2026-12-16): this edition does not build the on-device GGUF runtime
 * (`:llama-runtime`, CMake + NDK: libllama/libmtmd/libggml, ≈13 MB per ABI) or its
 * `libcyan_shared_gemma` prototype.
 *
 * The local-model engines ([com.fersaiyan.cyanbridge.localmodels]) still compile against this
 * object, and every call reports "no engine" instead of loading a native library:
 * `load` returns 0, so a caller's `check(handle != 0L)` fails with a Korean-friendly message and the
 * screen falls back to Gemini Live / Gemini direct, which is what this edition is for.
 *
 * The class and member names match `llama-runtime/src/main/java/.../UpstreamLlamaBridge.kt` and
 * `SharedGemmaBridge.kt`, so restoring the native module is a matter of dropping this file and
 * re-enabling `include(":llama-runtime")`.
 */
object UpstreamLlamaBridge {
    /** The upstream revision the native bridge had; kept for logs. */
    const val REVISION = "pocket-no-native"
    const val VISION = 1
    const val AUDIO = 2

    fun interface TokenSink {
        fun onToken(bytes: ByteArray)
    }

    fun load(
        modelPath: String,
        projectorPath: String?,
        contextSize: Int,
        threads: Int,
        embedding: Boolean,
        gpuLayers: Int,
    ): Long = 0L

    fun activeGpu(handle: Long): String? = null

    fun release(handle: Long) = Unit

    fun capabilities(handle: Long): Int = 0

    @Suppress("UNUSED_PARAMETER")
    fun generate(
        handle: Long,
        prompt: ByteArray,
        imagePaths: Array<String>,
        audioPath: String?,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        topK: Int,
        repeatPenalty: Float,
        seed: Int,
        grammar: String?,
        sink: TokenSink,
        stats: IntArray,
    ): ByteArray = ByteArray(0)

    fun cancel(handle: Long) = Unit

    fun tokenCount(handle: Long, text: ByteArray): Int = 0

    fun embed(handle: Long, text: ByteArray): FloatArray = FloatArray(0)
}

/** See [UpstreamLlamaBridge]: the shared-Gemma prototype's native library is not packaged either. */
object SharedGemmaBridge {
    const val REVISION = "pocket-no-native"

    fun interface TokenSink {
        fun onToken(bytes: ByteArray)
    }

    fun load(path: String, contextSize: Int, threads: Int): Long = 0L

    fun release(handle: Long) = Unit

    fun cancel(handle: Long) = Unit

    fun tokenCount(handle: Long, text: ByteArray): Int = 0

    fun decide(handle: Long, userPrompt: ByteArray, labels: Array<String>): FloatArray = FloatArray(0)

    @Suppress("UNUSED_PARAMETER")
    fun generate(
        handle: Long,
        prompt: ByteArray,
        maxTokens: Int,
        temperature: Float,
        topP: Float,
        topK: Int,
        repeatPenalty: Float,
        seed: Int,
        grammar: String?,
        sink: TokenSink,
        stats: IntArray,
    ): ByteArray = ByteArray(0)
}
