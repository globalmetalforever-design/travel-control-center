package com.example.smartcapture

data class ClassificationResult(
    val type: String,
    val isCertain: Boolean
)

object CaptureClassifier {

    fun classify(text: String): ClassificationResult {

        val lower = text.lowercase()

        val scores = mutableMapOf(
            "Receipt" to 0,
            "Invoice" to 0,
            "Flyer / Advertisement" to 0,
            "Notice" to 0,
            "Business Card" to 0,
            "Document" to 0,
            "Photo" to 0,
            "Other" to 0
        )

        // Receipt
        if (lower.contains("receipt")) scores["Receipt"] = scores["Receipt"]!! + 3
        if (lower.contains("subtotal")) scores["Receipt"] = scores["Receipt"]!! + 2
        if (lower.contains("total")) scores["Receipt"] = scores["Receipt"]!! + 1
        if (lower.contains("tax")) scores["Receipt"] = scores["Receipt"]!! + 1

        // Invoice
        if (lower.contains("invoice")) scores["Invoice"] = scores["Invoice"]!! + 4
        if (lower.contains("invoice no")) scores["Invoice"] = scores["Invoice"]!! + 2
        if (lower.contains("amount due")) scores["Invoice"] = scores["Invoice"]!! + 2

        // Flyer / Advertisement
        if (lower.contains("offer")) scores["Flyer / Advertisement"] =
            scores["Flyer / Advertisement"]!! + 2
        if (lower.contains("sale")) scores["Flyer / Advertisement"] =
            scores["Flyer / Advertisement"]!! + 2
        if (lower.contains("discount")) scores["Flyer / Advertisement"] =
            scores["Flyer / Advertisement"]!! + 2
        if (lower.contains("limited time")) scores["Flyer / Advertisement"] =
            scores["Flyer / Advertisement"]!! + 2

        // Notice
        if (lower.contains("notice")) scores["Notice"] = scores["Notice"]!! + 4
        if (lower.contains("important announcement")) scores["Notice"] =
            scores["Notice"]!! + 3

        // Business Card
        if (lower.contains("email")) scores["Business Card"] =
            scores["Business Card"]!! + 1
        if (lower.contains("mobile")) scores["Business Card"] =
            scores["Business Card"]!! + 1
        if (lower.contains("phone")) scores["Business Card"] =
            scores["Business Card"]!! + 1
        if (lower.contains("www.")) scores["Business Card"] =
            scores["Business Card"]!! + 1

        // Document
        if (lower.contains("signature")) scores["Document"] =
            scores["Document"]!! + 2
        if (lower.contains("application")) scores["Document"] =
            scores["Document"]!! + 2
        if (lower.contains("date of birth")) scores["Document"] =
            scores["Document"]!! + 2

        val best = scores.maxByOrNull { it.value }

        if (best == null || best.value < 2) {
            return ClassificationResult(
                type = "Not sure",
                isCertain = false
            )
        }

        return ClassificationResult(
            type = best.key,
            isCertain = true
        )
    }
}