package dev.musaed.app.data.extensions

/**
 * The links inside a plugin's files, and where they actually point.
 *
 * Claude's skills link to each other the way any folder does: every one of the reference plugin's
 * SKILL.md files opens with `[CONNECTORS.md](../../CONNECTORS.md)`. Musaed handed the body over as
 * written, so the model tried the literal `..` - which the file tool refuses, and rightly so,
 * because a path that can climb is a path that can climb out.
 *
 * So the link is resolved where the file is, against the component it belongs to, and written into
 * the body as the exact path the tool takes. A link that would leave the component is not silently
 * dropped and not quietly followed: it is marked, and it stays unreadable.
 */
object RelativeLinks {

    /** True when a link is one of ours to resolve: relative, and not a scheme or an anchor. */
    private fun isRelative(link: String): Boolean {
        val clean = link.trim()
        if (clean.isEmpty()) return false
        if (clean.startsWith("#") || clean.startsWith("/")) return false
        if (clean.contains("://") || clean.startsWith("mailto:")) return false
        return true
    }

    /**
     * The path inside the component that [link] points at from [fromPath], or null when the link
     * leaves the component or is not a relative link at all.
     *
     * Both paths are relative to the component's own root, never to the disk.
     */
    fun resolve(link: String, fromPath: String): String? {
        if (!isRelative(link)) return null
        val target = link.trim().substringBefore('#').substringBefore('?')
        if (target.isEmpty()) return null
        val base = fromPath.substringBeforeLast('/', "")
        val joined = if (base.isEmpty()) target else "$base/$target"
        val parts = ArrayDeque<String>()
        for (segment in joined.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> if (parts.isEmpty()) return null else parts.removeLast()
                else -> parts.addLast(segment)
            }
        }
        return if (parts.isEmpty()) null else parts.joinToString("/")
    }

    /**
     * [body] with every relative link rewritten to `<component>/<path>`, the form the file tool
     * takes, and every link that leaves the component marked as unreadable.
     *
     * [entryPath] is the file as installed, which includes the component's folder; [component] is
     * that folder. Nothing else in the text is touched.
     */
    fun rewrite(body: String, entryPath: String, component: String): String {
        if (!body.contains("](")) return body
        val inside = entryPath.removePrefix("$component/").ifEmpty { entryPath }
        val builder = StringBuilder(body.length + 64)
        var index = 0
        while (true) {
            val open = body.indexOf("](", index)
            if (open < 0) break
            val close = body.indexOf(')', open + 2)
            if (close < 0) break
            val link = body.substring(open + 2, close)
            builder.append(body, index, open + 2)
            val resolved = resolve(link, inside)
            val replacement = when {
                !isRelative(link) -> link
                resolved != null -> "$component/$resolved"
                else -> "$link (outside this component, so it cannot be read)"
            }
            builder.append(replacement)
            index = close
        }
        builder.append(body, index, body.length)
        return builder.toString()
    }
}
