package dev.musaed.app.data

/**
 * GitHub's failures reach the screen, so they are shown in Arabic like the rest of the app.
 * The technical sentence stays after the Arabic line, the same way [ErrorText] does it.
 */
object GitHubText {

    fun arabic(raw: String?): String {
        val message = raw?.trim().orEmpty()
        if (message.isEmpty()) return "حصل خطأ في GitHub. جرّب تاني."
        return when {
            message.contains("Enter owner/repo") || message.contains("Enter a GitHub repo") ->
                "اكتب owner/repo أو لينك github.com."

            message.contains("rate limit", ignoreCase = true) ->
                "GitHub وقف الطلبات مؤقتًا (rate limit). ضيف توكن من الإعدادات أو استنى شوية."

            message.contains("not found", ignoreCase = true) ->
                "مش لاقي الريبو أو المسار ده. اتأكد إنه موجود وإنه عام (public)."

            message.contains("no content", ignoreCase = true) ->
                "GitHub مرجّعش محتوى للملف ده."

            message.contains("Binary file", ignoreCase = true) ->
                "الملف ده باينري، مفيش معاينة ليه."

            message.contains("is a file, not a folder", ignoreCase = true) ->
                "المسار ده ملف مش فولدر."

            message.contains("previews files up to", ignoreCase = true) ->
                "الملف كبير على المعاينة."

            message.contains("Could not read GitHub response", ignoreCase = true) ->
                "رد GitHub مش مفهوم. جرّب تاني."

            message.contains("Could not open this repository") -> "مش قادر أفتح الريبو ده."
            message.contains("Could not open folder") -> "مش قادر أفتح الفولدر ده."
            message.contains("Could not open file") -> "مش قادر أفتح الملف ده."

            else -> message
        }
    }
}
