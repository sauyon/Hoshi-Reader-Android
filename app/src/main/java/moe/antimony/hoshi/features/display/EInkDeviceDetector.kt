package moe.antimony.hoshi.features.display

import android.os.Build

/**
 * Detects dedicated E-Ink Android readers (Supernote Nomad/Manta, Boox/Onyx,
 * Meebook/Boyue, Bigme, PocketBook, Kobo, reMarkable, HyRead, iReader, etc.)
 * so E-Ink rendering optimizations can default ON out of the box.
 */
internal object EInkDeviceDetector {
    private val vendorTokens = listOf(
        "supernote",
        "ratta",
        "onyx",
        "boox",
        "meebook",
        "boyue",
        "likebook",
        "bigme",
        "pocketbook",
        "kobo",
        "mooink",
        "remarkable",
        "hyread",
        "ireader",
        "zhangyue",
        "hanvon",
        "dasung",
        "moaan",
    )

    fun isEInkDevice(): Boolean = isEInkDevice(
        manufacturer = Build.MANUFACTURER,
        brand = Build.BRAND,
        model = Build.MODEL,
        device = Build.DEVICE,
    )

    fun isEInkDevice(
        manufacturer: String?,
        brand: String?,
        model: String?,
        device: String?,
    ): Boolean {
        val fields = listOfNotNull(manufacturer, brand, model, device)
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
        if (fields.isEmpty()) return false

        val combined = fields.joinToString(" ")
        if (vendorTokens.any { token -> combined.contains(token) }) {
            return true
        }
        val normalizedManufacturer = manufacturer?.trim()?.lowercase().orEmpty()
        val normalizedModel = model?.trim()?.lowercase().orEmpty()
        if (normalizedManufacturer == "hisense" &&
            (normalizedModel.startsWith("a5") ||
                normalizedModel.startsWith("a6") ||
                normalizedModel.startsWith("a7") ||
                normalizedModel.startsWith("a9") ||
                normalizedModel.contains("touch") ||
                normalizedModel.contains("hi reader"))
        ) {
            return true
        }
        return false
    }
}
