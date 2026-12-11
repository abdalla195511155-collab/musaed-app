package dev.musaed.app.data

/**
 * Turns the technical failure a provider or connector returned into something a person can act
 * on, in Arabic. Pure so the mapping is unit tested; the technical detail stays in the message
 * after the colon when there is one.
 */
object ErrorText {

    fun arabic(raw: String?): String {
        val message = raw?.trim().orEmpty()
        if (message.isEmpty()) return "حصل خطأ مش متوقع."
        // Already Arabic means it was written for the user (a failover summary, for one), so
        // mapping it again would replace it with the first code it happens to mention.
        if (message.any { it in '\u0600'..'\u06FF' }) return message

        fun detail(): String = message.substringAfter(':').trim().takeIf { it.isNotEmpty() && it != message }
            ?.let { " · $it" }
            .orEmpty()

        return when {
            message.contains("Key rejected") || message.contains("401") ->
                "المفتاح مرفوض (401). راجعه في الإعدادات." + detail()

            message.contains("No credit") || message.contains("402") ->
                "المفتاح ده مفيهوش رصيد (402)." + detail()

            message.contains("Access denied") || message.contains("403") ->
                "الوصول مرفوض (403)." + detail()

            message.contains("not found") && message.contains("404") ->
                "الموديل أو المسار مش موجود (404)." + detail()

            message.contains("Rate limited") || message.contains("429") ->
                "حد الطلبات (429). استنى شوية أو بدّل مفتاح." + detail()

            message.contains("Provider unavailable") || message.contains("50") && message.contains("HTTP") ->
                "المزوّد وقع دلوقتي. جرّب تاني بعد شوية."

            message.contains("Network error") || message.contains("unreachable") ->
                "مفيش اتصال بالنت."

            message.contains("Stream dropped") -> "الاتصال اتقطع أثناء الرد."

            message.contains("Could not reach this connector") -> "مش قادر أوصل للكونكتور."

            message.contains("Connector answered HTTP") -> "الكونكتور رد بخطأ." + detail()

            message.contains("did not open a session") -> "السيرفر ده مش بيفتح جلسة MCP."

            message.contains("declined") -> "رفضت تشغيل الأداة، فمساعد كمّل من غيرها."

            message.contains("blocked") -> "الأداة دي ممنوعة في إعدادات الكونكتور."

            message.contains("not installed") -> "الكونكتور ده مش متثبت."

            message.contains("Unable to resolve host") || message.contains("UnknownHost") ->
                "مش لاقي السيرفر. راجع الرابط أو اتصال النت."

            message.contains("CLEARTEXT") || message.contains("Cleartext") ->
                "السيرفر رفض اتصال غير مشفر. جرّب رابط https."

            message.contains("timed out") || message.contains("timeout") ->
                "السيرفر خد وقت طويل ومردش. جرّب تاني."

            message.contains("HTTP") -> "خطأ من المزوّد." + detail()

            else -> message
        }
    }
}
