package com.dvguzman.tanatl

import okhttp3.HttpUrl
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Locale
import javax.xml.parsers.SAXParserFactory

/**
 * Only accept direct children of the exact collection requested. Never use a server supplied
 * href as a new request URL. DAV names are paths, so + is a literal character.
 */
internal fun childOf(folder: HttpUrl, href: String): String? {
    val raw = URI(href.replace(" ", "%20"))
    require(raw.rawUserInfo == null && raw.rawQuery == null && raw.rawFragment == null)
    require(!raw.isOpaque && raw.rawPath != null && !href.startsWith("//"))
    rawSegments(raw.rawPath) // reject dot segments before the URL parser can normalize them away
    val target = requireNotNull(folder.resolve(href))
    require(target.scheme == folder.scheme && target.host == folder.host && target.port == folder.port)
    require(target.username.isEmpty() && target.password.isEmpty())
    val parent = folder.pathSegments.dropLastWhile { it.isEmpty() }
    val parts = target.pathSegments.dropLastWhile { it.isEmpty() }
    if (parts == parent) return null
    require(parts.size == parent.size + 1 && parts.dropLast(1) == parent)
    return checkedSegment(parts.last())
}

private class Properties {
    var collection = false
    var length: Long? = null
    var modified: Long? = null
    var etag: String? = null
    var valid = false
    fun merge(extra: Properties) {
        if (!extra.valid) return
        valid = true
        collection = collection || extra.collection
        length = extra.length ?: length
        modified = extra.modified ?: modified
        etag = extra.etag ?: etag
    }
}

internal fun parseListing(folder: HttpUrl, xml: String): List<RemoteItem> {
    // Parse a bounded, decoded string. Never allow an external entity, even on older Android XML parsers.
    if (xml.contains("<!DOCTYPE", true) || xml.contains("<!ENTITY", true)) throw RemoteException("Respuesta WebDAV no válida.")
    val result = linkedMapOf<String, RemoteItem>()
    val date = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.US)
    var found = false
    val handler = object : DefaultHandler() {
        private var depth = 0
        private var href = ""
        private var response = false
        private var stat: Properties? = null
        private var props = Properties()
        private val value = StringBuilder()
        override fun startElement(uri: String, local: String, qName: String, a: Attributes) {
            value.setLength(0)
            if (++depth > 32) throw RemoteException("Respuesta WebDAV demasiado compleja.")
            if (depth == 1 && (uri != "DAV:" || local != "multistatus"))
                throw RemoteException("La dirección no corresponde a una carpeta WebDAV.")
            if (uri != "DAV:") return
            if (depth == 2 && local == "response") {
                checkCancelled()
                response = true
                props = Properties()
                href = ""
            }
            if (!response) return
            if (depth == 3 && local == "propstat") stat = Properties()
            if (depth == 6 && local == "collection") stat?.collection = true
        }
        override fun characters(chars: CharArray, start: Int, length: Int) {
            if (value.length + length <= 16384) value.append(chars, start, length)
            else throw RemoteException("Respuesta WebDAV fuera de los límites admitidos.")
        }
        override fun endElement(uri: String, local: String, qName: String) {
            if (response && uri == "DAV:") {
                val text = value.toString().trim()
                when {
                    depth == 3 && local == "href" -> href = text
                    depth == 4 && local == "status" -> stat?.valid = text.substringAfter(" ").trimStart().startsWith("2")
                    depth == 5 && local == "getcontentlength" -> stat?.length = text.toLongOrNull()?.takeIf { it >= 0 }
                    depth == 5 && local == "getlastmodified" -> stat?.modified = runCatching { date.parse(text)?.time }.getOrNull()
                    depth == 5 && local == "getetag" && text.matches(Regex("\"[!#-~]{1,256}\"")) -> stat?.etag = text
                    depth == 3 && local == "propstat" -> { stat?.let(props::merge); stat = null }
                    depth == 2 && local == "response" -> {
                        response = false
                        if (href.isNotEmpty() && props.valid) {
                            try {
                                val name = childOf(folder, href)
                                if (name == null) found = props.collection
                                else result[name] = RemoteItem(name, props.collection,
                                    if (props.collection) 0 else props.length ?: -1, props.modified ?: 0, props.etag)
                            } catch (_: IllegalArgumentException) {
                                // Ignore an invalid or unrelated path without hiding valid siblings.
                            } catch (_: java.net.URISyntaxException) { }
                        }
                    }
                }
            }
            depth--
            value.setLength(0)
        }
    }
    try {
        SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser()
            .parse(InputSource(StringReader(xml.removePrefix("\uFEFF"))), handler)
    } catch (_: org.xml.sax.SAXException) {
        throw RemoteException("El servidor devolvió una lista WebDAV no válida.")
    }
    if (!found) throw RemoteException("La ruta no es una carpeta WebDAV disponible. Verifica la dirección.")
    return result.values.toList()
}
