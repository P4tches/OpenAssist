package dev.openassist.wake

import android.content.Context
import java.io.File
import java.io.IOException
import kotlin.io.DEFAULT_BUFFER_SIZE

/** Bundled sherpa-onnx English keyword-spotting model and runtime keyword file. */
object KwsModelStore {
    private const val ASSET_ROOT = "kws/en_gigaspeech"
    private const val VERSION = "gigaspeech-3.3m-int8-2024-01-01"
    private const val MARKER = ".openassist-kws-version"

    const val ENCODER = "encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
    const val DECODER = "decoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
    const val JOINER = "joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
    const val TOKENS = "tokens.txt"
    const val KEYWORDS = "keywords.txt"

    @Synchronized
    fun ensureModel(context: Context): File {
        val appContext = context.applicationContext
        val dir = File(appContext.filesDir, "kws/en_gigaspeech")
        val marker = File(dir, MARKER)
        val required = listOf(ENCODER, DECODER, JOINER, TOKENS)
        if (marker.isFile && marker.readText().trim() == VERSION &&
            required.all { File(dir, it).isFile }
        ) {
            return dir
        }
        if (dir.exists()) dir.deleteRecursively()
        if (!dir.mkdirs()) throw IOException("Could not create KWS model directory")
        try {
            for (name in required) {
                appContext.assets.open("$ASSET_ROOT/$name").use { input ->
                    File(dir, name).outputStream().use { output ->
                        input.copyTo(output, DEFAULT_BUFFER_SIZE * 8)
                    }
                }
            }
        } catch (e: IOException) {
            dir.deleteRecursively()
            throw IOException("Could not prepare bundled wake-word model", e)
        }
        marker.writeText(VERSION)
        return dir
    }

    fun writeKeywords(context: Context, keywords: List<String>): File {
        val dir = ensureModel(context)
        val file = File(dir, KEYWORDS)
        file.writeText(keywords.joinToString("\n") + "\n")
        return file
    }
}
