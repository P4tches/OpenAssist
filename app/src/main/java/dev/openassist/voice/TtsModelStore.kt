package dev.openassist.voice

import android.content.Context
import dev.openassist.core.data.SettingsRepository
import java.io.File
import java.io.IOException

/** Stores downloaded on-device TTS models under app-private storage. */
object TtsModelStore {
    private const val MODELS_DIR = "tts-models"
    private const val MARKER = ".openassist-tts-version"
    private const val COMBINED_LEXICON = "combined-lexicon.txt"

    fun modelDir(context: Context, spec: TtsModelSpec): File =
        File(context.applicationContext.filesDir, "$MODELS_DIR/${spec.id}")

    fun isReady(context: Context, spec: TtsModelSpec): Boolean {
        val dir = modelDir(context, spec)
        val marker = File(dir, MARKER)
        if (!marker.isFile || marker.readText().trim() != spec.version) return false
        return spec.files.all { file ->
            val f = File(dir, file.name)
            f.isFile && f.length() == file.sizeBytes
        }
    }

    @Synchronized
    fun ensureModel(context: Context, spec: TtsModelSpec): File {
        val dir = modelDir(context, spec)
        if (!isReady(context, spec)) {
            throw IOException(
                "${spec.displayName} voice model is not downloaded. " +
                    "Open Settings → Voice & wake word to download it."
            )
        }
        ensureCustomLexicon(dir, spec)
        if (spec.engine == SettingsRepository.TTS_ENGINE_PIPER) {
            ensureCombinedLexicon(dir, spec)
        }
        return dir
    }

    fun writeReadyMarker(destination: File, spec: TtsModelSpec) {
        File(destination, MARKER).writeText(spec.version)
    }

    @Synchronized
    fun deleteModel(context: Context, spec: TtsModelSpec): Boolean =
        modelDir(context, spec).deleteRecursively()

    fun lexiconPath(dir: File, spec: TtsModelSpec): String {
        if (spec.engine == SettingsRepository.TTS_ENGINE_PIPER) {
            return File(dir, COMBINED_LEXICON).absolutePath
        }
        val paths = mutableListOf<String>()
        spec.baseLexiconName?.let { paths += File(dir, it).absolutePath }
        spec.customLexiconName?.let { paths += File(dir, it).absolutePath }
        return paths.joinToString(",")
    }

    private fun ensureCombinedLexicon(dir: File, spec: TtsModelSpec) {
        val baseName = spec.baseLexiconName ?: return
        val customName = spec.customLexiconName ?: return
        val base = File(dir, baseName)
        val custom = File(dir, customName)
        if (!base.isFile || !custom.isFile) return
        val combined = File(dir, COMBINED_LEXICON)
        val expectedMin = base.length() + custom.length()
        if (combined.isFile && combined.length() >= expectedMin) return
        combined.outputStream().buffered().use { output ->
            base.inputStream().use { it.copyTo(output) }
            output.write('\n'.code)
            custom.inputStream().use { it.copyTo(output) }
        }
    }

    fun ensureCustomLexicon(dir: File, spec: TtsModelSpec) {
        val name = spec.customLexiconName ?: return
        val content = spec.customLexicon ?: return
        val file = File(dir, name)
        if (!file.isFile || file.readText() != content) {
            file.writeText(content)
        }
    }
}
