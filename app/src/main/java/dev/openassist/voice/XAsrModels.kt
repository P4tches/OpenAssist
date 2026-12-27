package dev.openassist.voice

import android.content.Context

data class XAsrModelFile(
    val name: String,
    val sizeBytes: Long,
    val crc32c: String
)

data class XAsrModelSpec(
    val id: String,
    val displayName: String,
    val summary: String,
    val baseUrl: String,
    val version: String = "x-asr-zh-en-480ms-int8-2026-06-05",
    val files: List<XAsrModelFile>
) {
    val isBundled: Boolean get() = false
    val totalSizeBytes: Long get() = files.sumOf { it.sizeBytes }
    val sizeLabel: String get() = "${(totalSizeBytes / 1_000_000L).coerceAtLeast(1L)} MB"
}

object XAsrModels {
    const val DEFAULT_ID = "xasr_zh_en_480ms"

    val XASR_ZH_EN_480 = XAsrModelSpec(
        id = DEFAULT_ID,
        displayName = "X-ASR 480 ms (streaming)",
        summary = "True streaming Zipformer · English + Chinese · Apache-2.0 · ~169 MB download",
        baseUrl = "https://huggingface.co/lorneluo/sherpa-onnx-x-asr-480ms-streaming-zipformer-transducer-zh-en-punct-int8-2026-06-05/resolve/main/",
        files = listOf(
            XAsrModelFile("encoder.int8.onnx", 155_278_641L, "YuaBdg=="),
            XAsrModelFile("decoder.onnx", 11_309_084L, "+5axuQ=="),
            XAsrModelFile("joiner.int8.onnx", 2_581_422L, "5XfGWw=="),
            XAsrModelFile("tokens.txt", 58_806L, "kH1fVA==")
        )
    )

    val all: List<XAsrModelSpec> = listOf(XASR_ZH_EN_480)

    fun byId(id: String?): XAsrModelSpec =
        all.firstOrNull { it.id == id } ?: XASR_ZH_EN_480

    fun resolveForUse(context: Context, requestedId: String?): XAsrModelSpec =
        byId(requestedId)
}
