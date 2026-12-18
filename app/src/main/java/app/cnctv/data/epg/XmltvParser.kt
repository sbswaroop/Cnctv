package app.cnctv.data.epg

import app.cnctv.data.model.EpgProgram
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.BufferedInputStream
import java.io.InputStream
import java.util.Calendar
import java.util.TimeZone
import java.util.zip.GZIPInputStream
import javax.xml.parsers.SAXParserFactory

data class ParsedXmltv(
    val channelAliases: Map<String, Set<String>>,
    val programsByChannelId: Map<String, List<EpgProgram>>
)

object XmltvParser {

    private val NON_ALNUM_REGEX = Regex("[^a-z0-9]")

    fun parse(inputStream: InputStream, windowStartMs: Long = 0L, windowEndMs: Long = Long.MAX_VALUE): ParsedXmltv {
        val buffered = BufferedInputStream(inputStream, 32 * 1024)
        buffered.mark(4)
        val b0 = buffered.read()
        val b1 = buffered.read()
        buffered.reset()
        val effectiveStream: InputStream = if (b0 == 0x1F && b1 == 0x8B) {
            GZIPInputStream(buffered, 32 * 1024)
        } else {
            buffered
        }

        val aliases = HashMap<String, MutableSet<String>>(512)
        val programs = HashMap<String, MutableList<EpgProgram>>(512)

        val factory = SAXParserFactory.newInstance().apply {
            isNamespaceAware = false
            try {
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", false)
                setFeature("http://xml.org/sax/features/external-general-entities", false)
                setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            } catch (_: Exception) {
                // Not all Android SAX implementations support every Xerces feature
            }
        }
        val parser = factory.newSAXParser()

        val handler = object : DefaultHandler() {
            private var inChannel = false
            private var currentChannelId = ""
            private var inDisplayName = false

            private var inProgramme = false
            private var progChannelId = ""
            private var progStartMs = 0L
            private var progEndMs = 0L
            private var progTitle = ""
            private var progDesc = ""
            private var inTitle = false
            private var inDesc = false

            private val textBuf = StringBuilder(256)

            override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
                val tag = (qName ?: localName ?: "").lowercase()
                when (tag) {
                    "channel" -> {
                        inChannel = true
                        currentChannelId = attributes?.getValue("id")?.trim().orEmpty()
                        if (currentChannelId.isNotEmpty()) {
                            val normId = normalizeLookupKey(currentChannelId)
                            if (normId.isNotEmpty()) {
                                aliases.getOrPut(currentChannelId) { LinkedHashSet() }.add(normId)
                            }
                        }
                    }
                    "display-name" -> if (inChannel) {
                        inDisplayName = true
                        textBuf.setLength(0)
                    }
                    "programme" -> {
                        inProgramme = true
                        progChannelId = attributes?.getValue("channel")?.trim().orEmpty()
                        progStartMs = parseXmltvTimestamp(attributes?.getValue("start"))
                        progEndMs = parseXmltvTimestamp(attributes?.getValue("stop"))
                        progTitle = ""
                        progDesc = ""
                    }
                    "title" -> if (inProgramme) {
                        inTitle = true
                        textBuf.setLength(0)
                    }
                    "desc" -> if (inProgramme) {
                        inDesc = true
                        textBuf.setLength(0)
                    }
                }
            }

            override fun characters(ch: CharArray?, start: Int, length: Int) {
                if (ch != null && (inDisplayName || inTitle || inDesc)) {
                    textBuf.append(ch, start, length)
                }
            }

            override fun endElement(uri: String?, localName: String?, qName: String?) {
                val tag = (qName ?: localName ?: "").lowercase()
                when (tag) {
                    "display-name" -> if (inDisplayName) {
                        val name = textBuf.toString().trim()
                        if (currentChannelId.isNotEmpty() && name.isNotEmpty()) {
                            val key = normalizeLookupKey(name)
                            if (key.isNotEmpty()) {
                                aliases.getOrPut(currentChannelId) { LinkedHashSet() }.add(key)
                            }
                        }
                        inDisplayName = false
                    }
                    "channel" -> {
                        inChannel = false
                        currentChannelId = ""
                    }
                    "title" -> if (inTitle) {
                        if (progTitle.isEmpty()) progTitle = textBuf.toString().trim()
                        inTitle = false
                    }
                    "desc" -> if (inDesc) {
                        if (progDesc.isEmpty()) progDesc = textBuf.toString().trim()
                        inDesc = false
                    }
                    "programme" -> {
                        if (progChannelId.isNotEmpty() && progTitle.isNotEmpty() &&
                            progStartMs > 0L && progEndMs > progStartMs &&
                            progEndMs >= windowStartMs && progStartMs <= windowEndMs
                        ) {
                            programs.getOrPut(progChannelId) { ArrayList() }.add(
                                EpgProgram(
                                    channelId = progChannelId,
                                    title = progTitle,
                                    description = progDesc,
                                    startMs = progStartMs,
                                    endMs = progEndMs
                                )
                            )
                        }
                        inProgramme = false
                        progChannelId = ""
                    }
                }
            }
        }

        effectiveStream.use { stream ->
            parser.parse(stream, handler)
        }

        val sortedPrograms = HashMap<String, List<EpgProgram>>(programs.size)
        for ((cid, list) in programs) {
            list.sortBy { it.startMs }
            sortedPrograms[cid] = list
        }
        return ParsedXmltv(aliases, sortedPrograms)
    }

    /**
     * Parses XMLTV timestamp formats such as:
     *   20261218143000 +0530
     *   20261218143000 -0400
     *   20261218143000
     *   202612181430
     */
    fun parseXmltvTimestamp(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val trimmed = raw.trim()
        val parts = trimmed.split(Regex("\s+"))
        val digits = parts[0]
        if (digits.length < 12) return 0L

        val year = digits.substring(0, 4).toIntOrNull() ?: return 0L
        val month = digits.substring(4, 6).toIntOrNull() ?: return 0L
        val day = digits.substring(6, 8).toIntOrNull() ?: return 0L
        val hour = digits.substring(8, 10).toIntOrNull() ?: return 0L
        val minute = digits.substring(10, 12).toIntOrNull() ?: return 0L
        val second = if (digits.length >= 14) digits.substring(12, 14).toIntOrNull() ?: 0 else 0

        val tz = if (parts.size >= 2) {
            val offset = parts[1]
            if ((offset.startsWith("+") || offset.startsWith("-")) && offset.length == 5) {
                TimeZone.getTimeZone("GMT${offset.substring(0, 3)}:${offset.substring(3, 5)}")
            } else {
                TimeZone.getTimeZone("UTC")
            }
        } else {
            TimeZone.getTimeZone("UTC")
        }

        val cal = Calendar.getInstance(tz).apply {
            clear()
            set(year, month - 1, day, hour, minute, second)
        }
        return cal.timeInMillis
    }

    fun normalizeLookupKey(raw: String): String =
        raw.lowercase()
            .replace(Regex("\b(hd\+?|sd|digital|india|in)\b"), "")
            .replace(NON_ALNUM_REGEX, "")
            .trim()
}
