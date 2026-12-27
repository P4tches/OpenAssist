package dev.openassist.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp

private const val APACHE_2 = "Apache-2.0"
private const val APACHE_2_URL = "https://www.apache.org/licenses/LICENSE-2.0"
private const val MIT = "MIT"
private const val MIT_URL = "https://opensource.org/license/mit"
private const val EPL_1 = "EPL-1.0"
private const val EPL_1_URL = "https://www.eclipse.org/legal/epl-v10.html"
private const val BSD_3 = "BSD-3-Clause"
private const val BSD_3_URL = "https://opensource.org/license/bsd-3-clause"

data class LicenseEntry(
    val name: String,
    val license: String,
    val licenseUrl: String,
    val detail: String? = null,
    val sourceUrl: String? = null
)

data class LicenseGroup(
    val title: String,
    val entries: List<LicenseEntry>
)

object AppLicenses {
    val groups: List<LicenseGroup> = listOf(
        LicenseGroup(
            title = "Application",
            entries = listOf(
                LicenseEntry(
                    name = "OpenAssist",
                    license = APACHE_2,
                    licenseUrl = APACHE_2_URL,
                    detail = "Local-first Android assistant",
                    sourceUrl = "https://github.com/P4tches/openassist"
                )
            )
        ),
        LicenseGroup(
            title = "Runtime libraries",
            entries = listOf(
                LicenseEntry(
                    name = "AndroidX libraries",
                    license = APACHE_2,
                    licenseUrl = APACHE_2_URL,
                    detail = "Core KTX 1.15.0, Activity Compose 1.9.3, Lifecycle 2.8.7, " +
                        "Compose BOM 2025.08.01 (UI/Foundation/Runtime), Material3 1.5.0-alpha08, " +
                        "Material Icons Extended 1.7.8, Room 2.7.1, DataStore 1.1.2, SQLite 2.5.0, " +
                        "and supporting AndroidX modules",
                    sourceUrl = "https://developer.android.com/jetpack/androidx"
                ),
                LicenseEntry(
                    name = "Kotlin Standard Library",
                    license = APACHE_2,
                    licenseUrl = APACHE_2_URL,
                    detail = "2.1.x",
                    sourceUrl = "https://kotlinlang.org/"
                ),
                LicenseEntry(
                    name = "Kotlinx Coroutines",
                    license = APACHE_2,
                    licenseUrl = APACHE_2_URL,
                    detail = "1.10.1 (core, Android, test)",
                    sourceUrl = "https://github.com/Kotlin/kotlinx.coroutines"
                ),
                LicenseEntry(
                    name = "Kotlinx Serialization JSON",
                    license = APACHE_2,
                    licenseUrl = APACHE_2_URL,
                    detail = "1.8.0",
                    sourceUrl = "https://github.com/Kotlin/kotlinx.serialization"
                ),
                LicenseEntry(
                    name = "OkHttp",
                    license = APACHE_2,
                    licenseUrl = APACHE_2_URL,
                    detail = "4.12.0",
                    sourceUrl = "https://github.com/square/okhttp"
                ),
                LicenseEntry(
                    name = "Okio",
                    license = APACHE_2,
                    licenseUrl = APACHE_2_URL,
                    detail = "3.6.0",
                    sourceUrl = "https://github.com/square/okio"
                ),
                LicenseEntry(
                    name = "Jsoup",
                    license = MIT,
                    licenseUrl = MIT_URL,
                    detail = "1.18.3",
                    sourceUrl = "https://github.com/jhy/jsoup"
                ),
                LicenseEntry(
                    name = "JSpecify",
                    license = APACHE_2,
                    licenseUrl = APACHE_2_URL,
                    detail = "1.0.0",
                    sourceUrl = "https://github.com/jspecify/jspecify"
                ),
                LicenseEntry(
                    name = "Guava ListenableFuture",
                    license = APACHE_2,
                    licenseUrl = APACHE_2_URL,
                    detail = "1.0",
                    sourceUrl = "https://github.com/google/guava"
                ),
                LicenseEntry(
                    name = "JetBrains Java Annotations",
                    license = APACHE_2,
                    licenseUrl = APACHE_2_URL,
                    detail = "23.0.0",
                    sourceUrl = "https://github.com/JetBrains/java-annotations"
                )
            )
        ),
        LicenseGroup(
            title = "Native runtime",
            entries = listOf(
                LicenseEntry(
                    name = "sherpa-onnx",
                    license = APACHE_2,
                    licenseUrl = APACHE_2_URL,
                    detail = "2.0.4 static-link AAR (speech recognition, TTS, KWS, speaker embeddings)",
                    sourceUrl = "https://github.com/k2-fsa/sherpa-onnx"
                ),
                LicenseEntry(
                    name = "ONNX Runtime",
                    license = MIT,
                    licenseUrl = MIT_URL,
                    detail = "Bundled inside the sherpa-onnx static-link AAR",
                    sourceUrl = "https://github.com/microsoft/onnxruntime"
                )
            )
        ),
        LicenseGroup(
            title = "Bundled models",
            entries = listOf(
                LicenseEntry(
                    name = "sherpa-onnx Zipformer KWS",
                    license = APACHE_2,
                    licenseUrl = APACHE_2_URL,
                    detail = "en_gigaspeech 3.3M int8 keyword-spotting model (bundled)",
                    sourceUrl = "https://github.com/k2-fsa/sherpa-onnx"
                ),
                LicenseEntry(
                    name = "WeSpeaker CAM++",
                    license = APACHE_2,
                    licenseUrl = APACHE_2_URL,
                    detail = "wespeaker_en_voxceleb_CAM++ speaker-embedding model (bundled)",
                    sourceUrl = "https://github.com/wenet-e2e/wespeaker"
                )
            )
        ),
        LicenseGroup(
            title = "Optional downloaded models",
            entries = listOf(
                LicenseEntry(
                    name = "X-ASR 480 ms streaming Zipformer",
                    license = APACHE_2,
                    licenseUrl = APACHE_2_URL,
                    detail = "English + Chinese streaming speech recognition (int8, ~169 MB)",
                    sourceUrl = "https://huggingface.co/lorneluo/sherpa-onnx-x-asr-480ms-streaming-zipformer-transducer-zh-en-punct-int8-2026-06-05"
                ),
                LicenseEntry(
                    name = "Piper Lessac medium",
                    license = MIT,
                    licenseUrl = MIT_URL,
                    detail = "en_US-lessac-medium VITS voice (~70 MB)",
                    sourceUrl = "https://huggingface.co/csukuangfj/vits-piper-en_US-lessac-medium"
                ),
                LicenseEntry(
                    name = "KittenTTS Nano 0.8",
                    license = APACHE_2,
                    licenseUrl = APACHE_2_URL,
                    detail = "English 15M voice model, 8 voices (~67 MB)",
                    sourceUrl = "https://huggingface.co/csukuangfj2/kitten-nano-en-v0_8-fp32"
                ),
                LicenseEntry(
                    name = "Kokoro-82M multi-lang v1.0",
                    license = APACHE_2,
                    licenseUrl = APACHE_2_URL,
                    detail = "82M parameter neural TTS, 54 voices (~360 MB)",
                    sourceUrl = "https://huggingface.co/csukuangfj/kokoro-multi-lang-v1_0"
                ),
                LicenseEntry(
                    name = "sherpa-onnx TTS lexicons",
                    license = APACHE_2,
                    licenseUrl = APACHE_2_URL,
                    detail = "lexicon-en-us.txt and lexicon-us-en.txt",
                    sourceUrl = "https://github.com/k2-fsa/sherpa-onnx"
                )
            )
        ),
        LicenseGroup(
            title = "Build and test only (not shipped)",
            entries = listOf(
                LicenseEntry(
                    name = "JUnit 4",
                    license = EPL_1,
                    licenseUrl = EPL_1_URL,
                    detail = "4.13.2",
                    sourceUrl = "https://github.com/junit-team/junit4"
                ),
                LicenseEntry(
                    name = "Hamcrest",
                    license = BSD_3,
                    licenseUrl = BSD_3_URL,
                    detail = "1.3 (JUnit dependency)",
                    sourceUrl = "https://github.com/hamcrest/JavaHamcrest"
                ),
                LicenseEntry(
                    name = "Robolectric",
                    license = MIT,
                    licenseUrl = MIT_URL,
                    detail = "4.18.1",
                    sourceUrl = "https://github.com/robolectric/robolectric"
                ),
                LicenseEntry(
                    name = "OkHttp MockWebServer",
                    license = APACHE_2,
                    licenseUrl = APACHE_2_URL,
                    detail = "4.12.0",
                    sourceUrl = "https://github.com/square/okhttp"
                )
            )
        )
    )
}

@Composable
fun rememberAppVersion(): String {
    val context = LocalContext.current
    return remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty().ifBlank { "0.1.0" }
    }
}

@Composable
fun AboutLicensesSection(appVersion: String, modifier: Modifier = Modifier) {
    val uriHandler = LocalUriHandler.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("About OpenAssist", style = MaterialTheme.typography.titleMedium)
                Text("Version $appVersion", style = MaterialTheme.typography.bodySmall)
                Text(
                    "Local-first Android assistant for your own OpenAI-compatible or Anthropic host. " +
                        "No analytics, crash upload, or telemetry.",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "OpenAssist is free software licensed under the Apache License 2.0. " +
                        "Third-party libraries and models keep their own licenses.",
                    style = MaterialTheme.typography.bodySmall
                )
                LinkText("Apache-2.0 license text", APACHE_2_URL) { uriHandler.openUri(it) }
            }
        }

        AppLicenses.groups.forEach { group ->
            Text(
                group.title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 8.dp, start = 4.dp)
            )
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    group.entries.forEachIndexed { index, entry ->
                        if (index > 0) HorizontalDivider()
                        LicenseRow(entry) { uriHandler.openUri(it) }
                    }
                }
            }
        }

        Text(
            "Tap a license name or Source link to open the corresponding notice in your browser.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun LicenseRow(entry: LicenseEntry, onOpenUrl: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(entry.name, style = MaterialTheme.typography.titleSmall)
        entry.detail?.let {
            Text(it, style = MaterialTheme.typography.bodySmall)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            LinkText(entry.license, entry.licenseUrl, onOpenUrl)
            entry.sourceUrl?.let { url ->
                LinkText("Source", url, onOpenUrl)
            }
        }
    }
}

@Composable
private fun LinkText(text: String, url: String, onOpenUrl: (String) -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.clickable { onOpenUrl(url) }
    )
}
