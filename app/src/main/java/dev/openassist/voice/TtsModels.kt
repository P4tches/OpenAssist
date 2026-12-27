package dev.openassist.voice

import android.speech.tts.Voice
import dev.openassist.core.data.SettingsRepository
import java.util.Locale

data class TtsVoiceInfo(
    val name: String,
    val localeTag: String,
    val quality: Int,
    val latency: Int,
    val requiresNetwork: Boolean,
    val engine: String = SettingsRepository.TTS_ENGINE_SYSTEM,
    val displayName: String = ""
) {
    val localeDisplay: String
        get() = Locale.forLanguageTag(localeTag).displayName.ifBlank { localeTag }

    val qualityLabel: String
        get() = when (quality) {
            Voice.QUALITY_VERY_HIGH -> "Very high"
            Voice.QUALITY_HIGH -> "High"
            Voice.QUALITY_NORMAL -> "Normal"
            Voice.QUALITY_LOW -> "Low"
            Voice.QUALITY_VERY_LOW -> "Very low"
            else -> "Unknown"
        }

    val connectionLabel: String
        get() = if (requiresNetwork) "Network" else "On-device"

    val displayLabel: String
        get() = listOf(
            displayName.ifBlank { localeDisplay },
            qualityLabel,
            connectionLabel
        ).joinToString(" • ")
}

data class TtsModelFile(
    val name: String,
    val sizeBytes: Long,
    val crc32c: String,
    val url: String? = null
)

data class TtsModelSpec(
    val id: String,
    val engine: String,
    val displayName: String,
    val summary: String,
    val baseUrl: String,
    val version: String,
    val files: List<TtsModelFile>,
    val defaultVoiceName: String,
    val voiceOptions: List<TtsVoiceInfo>,
    val baseLexiconName: String?,
    val speechSpeed: Float = 1.0f,
    val customLexiconName: String? = null,
    val customLexicon: String? = null
) {
    val totalSizeBytes: Long get() = files.sumOf { it.sizeBytes }
    val sizeLabel: String get() = "${(totalSizeBytes / 1_000_000L).coerceAtLeast(1L)} MB"
    val defaultSid: Int
        get() = voiceOptions.indexOfFirst { it.name == defaultVoiceName }.coerceAtLeast(0)

    fun validVoiceName(name: String?): String? =
        name?.takeIf { voiceOptions.any { voice -> voice.name == it } }

    fun sidForVoice(name: String?): Int {
        val voice = validVoiceName(name) ?: return defaultSid
        return voiceOptions.indexOfFirst { it.name == voice }.coerceAtLeast(0)
    }
}

object TtsModels {
    private const val LEXICON_EN_US_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/lexicon-en-us.txt"

    private const val CUSTOM_LEXICON_PIPER = """openassist || ˈ o ʊ p ə n ə s ˈ ɪ s t
llm || ˌ ɛ l ɛ l ˈ ɛ m
gpt || ʤ ˈ i p ˈ i t ˈ i
mcp || ˈ ɛ m s ˈ i p ˈ i
tts || t ˈ i t ˈ i ˈ ɛ s
"""

    private const val CUSTOM_LEXICON_KOKORO = """openassist ˈ O p ᵊ n ə s ˈ ɪ s t
wifi w ˈ I f ˌ I
api ˌ A p ˈ i ˈ I
ai ˌ A ˈ I
llm ˌ ɛ l ɛ l ˈ ɛ m
gpt ʤ ˈ i p ˈ i t ˈ i
mcp ˈ ɛ m s ˈ i p ˈ i
tts t ˈ i t ˈ i ˈ ɛ s
"""

    private val piperVoices = listOf(
        TtsVoiceInfo(
            name = "piper:0",
            localeTag = "en-US",
            quality = Voice.QUALITY_HIGH,
            latency = Voice.LATENCY_NORMAL,
            requiresNetwork = false,
            engine = SettingsRepository.TTS_ENGINE_PIPER,
            displayName = "Lessac — American female (medium)"
        )
    )

    private val kittenRawVoices = listOf(
        0 to ("Jasper" to "American male"),
        1 to ("Bella" to "American female"),
        2 to ("Bruno" to "American male"),
        3 to ("Luna" to "American female"),
        4 to ("Hugo" to "American male"),
        5 to ("Rosie" to "American female"),
        6 to ("Leo" to "American male"),
        7 to ("Kiki" to "American female")
    )

    val kittenVoices: List<TtsVoiceInfo> = kittenRawVoices.map { (sid, pair) ->
        TtsVoiceInfo(
            name = "kitten:$sid",
            localeTag = "en-US",
            quality = Voice.QUALITY_HIGH,
            latency = Voice.LATENCY_NORMAL,
            requiresNetwork = false,
            engine = SettingsRepository.TTS_ENGINE_KITTEN,
            displayName = "${pair.first} — ${pair.second}"
        )
    }

    private val kokoroRawVoices = listOf(
        "af_alloy", "af_aoede", "af_bella", "af_heart", "af_jessica", "af_kore",
        "af_nicole", "af_nova", "af_river", "af_sarah", "af_sky",
        "am_adam", "am_echo", "am_eric", "am_fenrir", "am_liam", "am_michael",
        "am_onyx", "am_puck", "am_santa",
        "bf_alice", "bf_emma", "bf_isabella", "bf_lily",
        "bm_daniel", "bm_fable", "bm_george", "bm_lewis",
        "ef_dora", "em_alex", "ff_siwis",
        "hf_alpha", "hf_beta", "hm_omega", "hm_psi",
        "if_sara", "im_nicola",
        "jf_alpha", "jf_gongitsune", "jf_nezumi", "jf_tebukuro", "jm_kumo",
        "pf_dora", "pm_alex", "pm_santa",
        "zf_xiaobei", "zf_xiaoni", "zf_xiaoxiao", "zf_xiaoyi",
        "zm_yunjian", "zm_yunxi", "zm_yunxia", "zm_yunyang",
        "em_santa"
    )

    val kokoroVoices: List<TtsVoiceInfo> = kokoroRawVoices.mapIndexed { sid, code ->
        val prefix = code.substringBefore('_')
        val name = code.substringAfter('_')
        val locale = when (prefix) {
            "af", "am" -> "en-US"
            "bf", "bm" -> "en-GB"
            "ef", "em" -> "es-ES"
            "ff" -> "fr-FR"
            "hf", "hm" -> "hi-IN"
            "if", "im" -> "it-IT"
            "jf", "jm" -> "ja-JP"
            "pf", "pm" -> "pt-BR"
            else -> "zh-CN"
        }
        val gender = if (prefix.endsWith("f")) "female" else "male"
        val region = when (prefix) {
            "af", "am" -> "American"
            "bf", "bm" -> "British"
            "ef", "em" -> "Spanish"
            "ff" -> "French"
            "hf", "hm" -> "Hindi"
            "if", "im" -> "Italian"
            "jf", "jm" -> "Japanese"
            "pf", "pm" -> "Portuguese (Brazil)"
            else -> "Chinese"
        }
        TtsVoiceInfo(
            name = "kokoro:$sid",
            localeTag = locale,
            quality = Voice.QUALITY_HIGH,
            latency = Voice.LATENCY_NORMAL,
            requiresNetwork = false,
            engine = SettingsRepository.TTS_ENGINE_KOKORO,
            displayName = "${name.replaceFirstChar { it.uppercase() }} — $region $gender"
        )
    }

    val PIPER = TtsModelSpec(
        id = "piper_en_us_lessac_medium",
        engine = SettingsRepository.TTS_ENGINE_PIPER,
        displayName = "Piper (Lessac medium)",
        summary = "Fast on-device VITS voice · English (US) · MIT · ~70 MB",
        baseUrl = "https://huggingface.co/csukuangfj/vits-piper-en_US-lessac-medium/resolve/main/",
        version = "piper-en_US-lessac-medium-sherpa-2026-12-23",
        files = listOf(
            TtsModelFile(
                name = "model.onnx",
                sizeBytes = 63_201_425L,
                crc32c = "n/UxLA==",
                url = "https://huggingface.co/csukuangfj/vits-piper-en_US-lessac-medium/resolve/main/en_US-lessac-medium.onnx"
            ),
            TtsModelFile("tokens.txt", 921L, "daloxQ=="),
            TtsModelFile(
                name = "lexicon-en-us.txt",
                sizeBytes = 6_305_773L,
                crc32c = "t7+Dgg==",
                url = LEXICON_EN_US_URL
            )
        ),
        defaultVoiceName = "piper:0",
        voiceOptions = piperVoices,
        baseLexiconName = "lexicon-en-us.txt",
        speechSpeed = 1.0f,
        customLexiconName = "openassist-lexicon.txt",
        customLexicon = CUSTOM_LEXICON_PIPER
    )

    val KITTEN = TtsModelSpec(
        id = "kitten_nano_en_v0_8_fp32",
        engine = SettingsRepository.TTS_ENGINE_KITTEN,
        displayName = "KittenTTS Nano 0.8",
        summary = "Ultra-light 15M voice · English · 8 voices · Apache-2.0 · ~67 MB",
        baseUrl = "https://huggingface.co/csukuangfj2/kitten-nano-en-v0_8-fp32/resolve/main/",
        version = "kitten-nano-en-v0_8-fp32-sherpa-2026-12-23",
        files = listOf(
            TtsModelFile(
                name = "model.onnx",
                sizeBytes = 56_768_002L,
                crc32c = "zUn4jA==",
                url = "https://huggingface.co/csukuangfj2/kitten-nano-en-v0_8-fp32/resolve/main/model.fp32.onnx"
            ),
            TtsModelFile("tokens.txt", 1_064L, "ni83Pw=="),
            TtsModelFile("voices.bin", 3_276_800L, "x46lOw=="),
            TtsModelFile(
                name = "lexicon-en-us.txt",
                sizeBytes = 6_305_773L,
                crc32c = "t7+Dgg==",
                url = LEXICON_EN_US_URL
            )
        ),
        defaultVoiceName = "kitten:1",
        voiceOptions = kittenVoices,
        baseLexiconName = "lexicon-en-us.txt",
        // Kitten's Bella voice has a 0.8 speed prior baked into the model.
        speechSpeed = 1.6f,
        customLexiconName = "openassist-lexicon.txt",
        customLexicon = CUSTOM_LEXICON_PIPER
    )

    val KOKORO = TtsModelSpec(
        id = "kokoro_v1_0_fp32",
        engine = SettingsRepository.TTS_ENGINE_KOKORO,
        displayName = "Kokoro-82M",
        summary = "On-device neural voice · English · 54 voices · Apache-2.0 · ~360 MB",
        baseUrl = "https://huggingface.co/csukuangfj/kokoro-multi-lang-v1_0/resolve/main/",
        version = "kokoro-fp32-v1_0-2026-12-23",
        files = listOf(
            TtsModelFile("model.onnx", 325_560_556L, "El1o3Q=="),
            TtsModelFile("voices.bin", 28_200_960L, "BXGj9w=="),
            TtsModelFile("tokens.txt", 687L, "svHfRA=="),
            TtsModelFile("lexicon-us-en.txt", 5_956_885L, "lNjk4w==")
        ),
        defaultVoiceName = "kokoro:3",
        voiceOptions = kokoroVoices,
        baseLexiconName = "lexicon-us-en.txt",
        speechSpeed = 1.15f,
        customLexiconName = "openassist-lexicon.txt",
        customLexicon = CUSTOM_LEXICON_KOKORO
    )

    val all: List<TtsModelSpec> = listOf(PIPER, KITTEN, KOKORO)

    fun byEngine(engine: String?): TtsModelSpec? =
        all.firstOrNull { it.engine == engine }

    fun byId(id: String?): TtsModelSpec? =
        all.firstOrNull { it.id == id }

    fun defaultVoiceOptions(engine: String?): List<TtsVoiceInfo> =
        byEngine(engine)?.voiceOptions.orEmpty()
}
