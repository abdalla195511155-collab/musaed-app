package dev.musaed.app.data.extract

/**
 * A small, tolerant XML tokenizer for the OOXML parts this module reads.
 *
 * It is deliberately not a validating parser: it walks tags, attributes and text and reports them
 * in document order. That keeps the module free of platform XML behaviour differences (and of
 * external-entity handling), and it never throws on a malformed part: a truncated document simply
 * ends early, and the caller reports a partial result.
 */
internal object TinyXml {

    sealed class Event {
        data class Start(val name: String, val attributes: Map<String, String>, val selfClosing: Boolean) : Event()
        data class End(val name: String) : Event()
        data class Text(val text: String) : Event()
    }

    /** Local name without a namespace prefix: "w:p" becomes "p". */
    fun localName(name: String): String = if (name.contains(':')) name.substringAfter(':') else name

    fun walk(xml: String, onEvent: (Event) -> Unit) {
        var index = 0
        val length = xml.length
        val text = StringBuilder()

        fun flushText() {
            if (text.isNotEmpty()) {
                onEvent(Event.Text(TextUtil.unescapeXmlEntities(text.toString())))
                text.setLength(0)
            }
        }

        while (index < length) {
            val c = xml[index]
            if (c != '<') {
                text.append(c)
                index++
                continue
            }
            if (xml.startsWith("<!--", index)) {
                val end = xml.indexOf("-->", index + 4)
                index = if (end < 0) length else end + 3
                continue
            }
            if (xml.startsWith("<![CDATA[", index)) {
                val end = xml.indexOf("]]>", index + 9)
                val content = if (end < 0) xml.substring(index + 9) else xml.substring(index + 9, end)
                flushText()
                if (content.isNotEmpty()) onEvent(Event.Text(content))
                index = if (end < 0) length else end + 3
                continue
            }
            if (xml.startsWith("<?", index)) {
                val end = xml.indexOf("?>", index + 2)
                index = if (end < 0) length else end + 2
                continue
            }
            if (xml.startsWith("<!", index)) {
                val end = xml.indexOf('>', index + 2)
                index = if (end < 0) length else end + 1
                continue
            }
            if (xml.startsWith("</", index)) {
                val end = xml.indexOf('>', index + 2)
                if (end < 0) break
                flushText()
                val name = xml.substring(index + 2, end).trim()
                onEvent(Event.End(name))
                index = end + 1
                continue
            }
            // Start tag: read the name, then attributes, respecting quoted values.
            flushText()
            var cursor = index + 1
            val nameStart = cursor
            while (cursor < length && !xml[cursor].isWhitespace() && xml[cursor] != '>' && xml[cursor] != '/') cursor++
            val name = xml.substring(nameStart, cursor)
            val attributes = LinkedHashMap<String, String>()
            var selfClosing = false
            while (cursor < length) {
                while (cursor < length && xml[cursor].isWhitespace()) cursor++
                if (cursor >= length) break
                when {
                    xml[cursor] == '>' -> {
                        cursor++
                        break
                    }
                    xml[cursor] == '/' && cursor + 1 < length && xml[cursor + 1] == '>' -> {
                        selfClosing = true
                        cursor += 2
                        break
                    }
                    else -> {
                        val attrStart = cursor
                        while (cursor < length && !xml[cursor].isWhitespace() && xml[cursor] != '=' && xml[cursor] != '>' && xml[cursor] != '/') cursor++
                        val attrName = xml.substring(attrStart, cursor)
                        while (cursor < length && xml[cursor].isWhitespace()) cursor++
                        if (cursor < length && xml[cursor] == '=') {
                            cursor++
                            while (cursor < length && xml[cursor].isWhitespace()) cursor++
                            if (cursor < length && (xml[cursor] == '"' || xml[cursor] == '\'')) {
                                val quote = xml[cursor]
                                cursor++
                                val valueStart = cursor
                                while (cursor < length && xml[cursor] != quote) cursor++
                                val value = xml.substring(valueStart, minOf(cursor, length))
                                if (cursor < length) cursor++
                                if (attrName.isNotEmpty()) {
                                    attributes[attrName] = TextUtil.unescapeXmlEntities(value)
                                }
                            } else {
                                val valueStart = cursor
                                while (cursor < length && !xml[cursor].isWhitespace() && xml[cursor] != '>') cursor++
                                if (attrName.isNotEmpty()) {
                                    attributes[attrName] = TextUtil.unescapeXmlEntities(xml.substring(valueStart, cursor))
                                }
                            }
                        } else if (attrName.isNotEmpty()) {
                            attributes[attrName] = ""
                        } else {
                            cursor++
                        }
                    }
                }
            }
            if (name.isNotEmpty()) onEvent(Event.Start(name, attributes, selfClosing))
            index = cursor
        }
        flushText()
    }

    /** Every text node under the elements named [elementName], concatenated. */
    fun textOf(xml: String, elementName: String): String {
        val out = StringBuilder()
        var depth = 0
        walk(xml) { event ->
            when (event) {
                is Event.Start -> {
                    if (localName(event.name) == elementName) depth++
                }
                is Event.End -> {
                    if (localName(event.name) == elementName && depth > 0) depth--
                }
                is Event.Text -> if (depth > 0) out.append(event.text)
            }
        }
        return out.toString()
    }
}
