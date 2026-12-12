package com.oxied.app.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.oxied.app.nativebridge.OxiedNative
import com.oxied.app.root.RootBridge
import com.oxied.app.root.RootStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.coroutines.resume

data class MlbbHeroAsset(
    val name: String,
    val tags: List<String>
)

data class MlbbItemUi(
    val name: String,
    val reason: String
)

data class MlbbAdviceResult(
    val detectedHeroes: List<String>,
    val items: List<MlbbItemUi>,
    val statusMessage: String
)

object MlbbAdvisor {

    val ROLES = listOf(
        "tank" to "Tank",
        "marksman" to "MM",
        "mage" to "Mage",
        "fighter" to "Fighter",
        "assassin" to "Assn"
    )

    val THREAT_TAGS = listOf(
        "high_regen" to "Regen",
        "burst_magic" to "Burst Mg",
        "dps_magic" to "DPS Mg",
        "crit_as" to "Crit/AS",
        "phy_burst" to "Fisik",
        "heavy_cc" to "CC",
        "high_hp_tank" to "Tank"
    )

    @Volatile
    private var cachedHeroes: List<MlbbHeroAsset>? = null

    fun loadHeroes(context: Context): List<MlbbHeroAsset> {
        cachedHeroes?.let { return it }
        val loaded = runCatching {
            val raw = context.assets.open("mlbb_heroes.json").bufferedReader(Charsets.UTF_8).use {
                it.readText()
            }
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val name = obj.optString("name").trim()
                    if (name.isBlank()) continue
                    val tagsArr = obj.optJSONArray("tags")
                    val tags = buildList {
                        if (tagsArr != null) {
                            for (j in 0 until tagsArr.length()) {
                                val t = tagsArr.optString(j).trim()
                                if (t.isNotBlank()) add(t)
                            }
                        }
                    }
                    add(MlbbHeroAsset(name, tags))
                }
            }
        }.getOrDefault(emptyList())
        cachedHeroes = loaded
        return loaded
    }

    fun analyzeManual(manualTags: Set<String>, role: String, heroesPrefix: List<String> = emptyList()): MlbbAdviceResult {
        val tagsCsv = manualTags.joinToString(",")
        val ocrInput = heroesPrefix.joinToString(" ")
        val json = OxiedNative.analyzeMlbbCounter(ocrInput, tagsCsv, role)
        return parseReport(json, statusPrefix = "")
    }

    suspend fun scanScreenAndAnalyze(
        context: Context,
        manualTags: Set<String>,
        role: String
    ): MlbbAdviceResult {
        if (RootBridge.status.value != RootStatus.GRANTED) {
            return MlbbAdviceResult(
                detectedHeroes = emptyList(),
                items = analyzeManual(manualTags, role).items,
                statusMessage = "Scan layar butuh Root. Gunakan Quick Counter di bawah."
            )
        }

        val capturedPath = RootBridge.captureScreenForOcr().getOrElse { err ->
            return MlbbAdviceResult(
                detectedHeroes = emptyList(),
                items = analyzeManual(manualTags, role).items,
                statusMessage = "Gagal ambil layar: ${err.message ?: "error"}"
            )
        }.trim()

        val scanFile = File(capturedPath.ifBlank { File(context.cacheDir, "oxied_scan.png").absolutePath })
        val bitmap = withContext(Dispatchers.IO) {
            runCatching {
                if (!scanFile.exists()) return@runCatching null
                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                BitmapFactory.decodeFile(scanFile.absolutePath, opts)
            }.getOrNull()
        }
        runCatching { scanFile.delete() }

        if (bitmap == null) {
            return MlbbAdviceResult(
                detectedHeroes = emptyList(),
                items = analyzeManual(manualTags, role).items,
                statusMessage = "Screenshot tidak terbaca. Gunakan Quick Counter."
            )
        }

        val ocrText = runMlKitOcr(bitmap)
        bitmap.recycle()

        val json = withContext(Dispatchers.Default) {
            OxiedNative.analyzeMlbbCounter(ocrText, manualTags.joinToString(","), role)
        }
        return parseReport(
            json = json,
            statusPrefix = if (ocrText.isBlank()) "Teks tidak terbaca. Pakai Quick Counter." else ""
        )
    }

    private suspend fun runMlKitOcr(bitmap: Bitmap): String = suspendCancellableCoroutine { cont ->
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val image = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(image)
            .addOnSuccessListener { visionText ->
                recognizer.close()
                if (cont.isActive) cont.resume(visionText.text)
            }
            .addOnFailureListener {
                recognizer.close()
                if (cont.isActive) cont.resume("")
            }
    }

    private fun parseReport(json: String, statusPrefix: String): MlbbAdviceResult {
        return try {
            val obj = JSONObject(json)
            val heroesArr = obj.optJSONArray("detected_heroes")
            val heroes = buildList {
                if (heroesArr != null) {
                    for (i in 0 until heroesArr.length()) {
                        val h = heroesArr.optString(i)
                        if (h.isNotBlank()) add(h)
                    }
                }
            }
            val itemsArr = obj.optJSONArray("items")
            val items = buildList {
                if (itemsArr != null) {
                    for (i in 0 until itemsArr.length()) {
                        val itemObj = itemsArr.optJSONObject(i) ?: continue
                        val name = itemObj.optString("name")
                        val reason = itemObj.optString("reason")
                        if (name.isNotBlank()) add(MlbbItemUi(name, reason))
                    }
                }
            }
            val msg = when {
                heroes.isNotEmpty() -> "Terdeteksi: ${heroes.joinToString(", ")}"
                statusPrefix.isNotBlank() -> statusPrefix
                items.isNotEmpty() -> "Saran item dari Quick Counter"
                else -> "Ketuk 'Scan Layar' saat Draft/Loading atau pilih ancaman."
            }
            MlbbAdviceResult(heroes, items, msg)
        } catch (_: Throwable) {
            MlbbAdviceResult(emptyList(), emptyList(), "Gagal memproses saran item")
        }
    }
}
