package com.geeui.voice.face

import android.content.Context
import java.io.Closeable
import java.io.File

/**
 * One RKNN model on the robot NPU, through the librknnrt.so shipped in this APK (rknpu2 1.4.0).
 *
 * The system /vendor/lib64/librknnrt.so is 1.3.0 and crashed the robot on int8 detectors in
 * the bench (8 Dec 2026): it is never loaded. The runtime is opened by full path from the
 * APK lib folder, and the model is refused if the runtime does not report 1.4.x.
 */
class RknnModel private constructor(private var handle: Long, val version: String) : Closeable {
    val inputSize: Int get() = nativeInputSize(handle)

    /** Runs one uint8 NHWC input; returns every output as floats. */
    @Synchronized
    fun run(input: ByteArray): List<FloatArray> {
        check(handle != 0L) { "modèle fermé" }
        val out = nativeRun(handle, input) ?: throw IllegalStateException("NPU : ${nativeLastError()}")
        return out.toList()
    }

    @Synchronized
    override fun close() {
        if (handle != 0L) nativeClose(handle)
        handle = 0L
    }

    companion object {
        private const val RUNTIME = "librknnrt.so"
        private const val EXPECTED = "1.4."

        init {
            System.loadLibrary("ruxrknn")
        }

        /** Path of the bundled runtime; needs extracted native libs (useLegacyPackaging). */
        fun runtimePath(context: Context): File = File(context.applicationInfo.nativeLibraryDir, RUNTIME)

        fun fromAsset(context: Context, asset: String): RknnModel {
            val lib = runtimePath(context)
            require(lib.isFile) { "runtime NPU absent de l'APK : ${lib.path}" }
            val bytes = context.assets.open(asset).use { it.readBytes() }
            val h = nativeOpen(lib.absolutePath, bytes)
            if (h == 0L) throw IllegalStateException("NPU : ${nativeLastError()}")
            val version = nativeVersion(h)
            if (!version.startsWith(EXPECTED)) {
                nativeClose(h)
                throw IllegalStateException("runtime NPU inattendu : $version")
            }
            return RknnModel(h, version)
        }

        @JvmStatic private external fun nativeOpen(libPath: String, model: ByteArray): Long
        @JvmStatic private external fun nativeVersion(handle: Long): String
        @JvmStatic private external fun nativeInputSize(handle: Long): Int
        @JvmStatic private external fun nativeRun(handle: Long, input: ByteArray): Array<FloatArray>?
        @JvmStatic private external fun nativeLastError(): String
        @JvmStatic private external fun nativeClose(handle: Long)
    }
}
