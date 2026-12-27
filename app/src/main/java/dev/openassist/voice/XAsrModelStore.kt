package dev.openassist.voice

import android.content.Context
import java.io.File
import java.io.IOException

/** Stores downloaded X-ASR streaming models under app-private storage. */
object XAsrModelStore {
    private const val MODELS_DIR = "x-asr-models"
    private const val MARKER = ".openassist-model-version"

    const val ENCODER = "encoder.int8.onnx"
    const val DECODER = "decoder.onnx"
    const val JOINER = "joiner.int8.onnx"
    const val TOKENS = "tokens.txt"

    fun modelDir(context: Context, spec: XAsrModelSpec): File =
        File(context.applicationContext.filesDir, "$MODELS_DIR/${spec.id}")

    fun isReady(context: Context, spec: XAsrModelSpec): Boolean {
        val dir = modelDir(context, spec)
        val marker = File(dir, MARKER)
        if (!marker.isFile || marker.readText().trim() != spec.version) return false
        return spec.files.all { file ->
            val f = File(dir, file.name)
            f.isFile && f.length() == file.sizeBytes
        }
    }

    @Synchronized
    fun ensureModel(context: Context, spec: XAsrModelSpec): File {
        val destination = modelDir(context.applicationContext, spec)
        if (isReady(context.applicationContext, spec)) return destination
        throw IOException(
            "Speech model \"${spec.displayName}\" is not downloaded. " +
                "Open Settings → Voice & wake word to download it."
        )
    }

    fun writeReadyMarker(destination: File, spec: XAsrModelSpec) {
        File(destination, MARKER).writeText(spec.version)
    }

    @Synchronized
    fun deleteModel(context: Context, spec: XAsrModelSpec): Boolean =
        modelDir(context.applicationContext, spec).deleteRecursively()
}
