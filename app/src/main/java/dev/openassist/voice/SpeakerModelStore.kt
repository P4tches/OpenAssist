package dev.openassist.voice

import android.content.Context
import java.io.File
import java.io.IOException
import kotlin.io.DEFAULT_BUFFER_SIZE

/** Stores the bundled speaker-embedding model in app-private storage. */
object SpeakerModelStore {
    private const val DIR = "speaker-models"
    private const val ASSET = "speaker/wespeaker_en_voxceleb_CAM++.onnx"
    private const val FILE_NAME = "wespeaker_en_voxceleb_CAM++.onnx"
    private const val EXPECTED_SIZE = 29_281_675L

    @Synchronized
    fun ensureModel(context: Context): File {
        val appContext = context.applicationContext
        val dir = File(appContext.filesDir, DIR)
        val target = File(dir, FILE_NAME)
        if (target.isFile && target.length() == EXPECTED_SIZE) return target
        if (!dir.exists() && !dir.mkdirs()) {
            throw IOException("Could not create speaker model directory")
        }
        val temp = File(dir, "$FILE_NAME.part")
        runCatching { temp.delete() }
        try {
            appContext.assets.open(ASSET).use { input ->
                temp.outputStream().use { output ->
                    input.copyTo(output, DEFAULT_BUFFER_SIZE * 8)
                }
            }
            if (temp.length() != EXPECTED_SIZE) {
                throw IOException("Bundled speaker model has unexpected size")
            }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
        } catch (e: Exception) {
            runCatching { temp.delete() }
            throw IOException("Could not prepare speaker model", e)
        }
        return target
    }
}
