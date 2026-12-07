package com.example.jarvis.news.core

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.StringReader
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

data class ParsedFeedItem(
    val guid: String?,
    val link: String,
    val title: String,
    val description: String?,
    val publishedAt: Instant?,
    val updatedAt: Instant? = null
)

class RssFeedParseException(message: String, cause: Throwable? = null) :
    IllegalArgumentException(message, cause)

object RssFeedParser {
    const val MAX_XML_BYTES = 2 * 1024 * 1024
    const val MAX_ITEMS = 500

    fun parse(xml: String): List<ParsedFeedItem> {
        require(xml.toByteArray(Charsets.UTF_8).size <= MAX_XML_BYTES) {
            "Feed exceeds the 2 MiB size limit"
        }

        val document = try {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                isXIncludeAware = false
                isExpandEntityReferences = false
                setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                setFeature("http://xml.org/sax/features/external-general-entities", false)
                setFeature("http://xml.org/sax/features/external-parameter-entities", false)
                setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
                setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
                setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
            }
            factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        } catch (exception: Exception) {
            throw RssFeedParseException("Feed XML is invalid or unsafe", exception)
        }

        val root = document.documentElement ?: throw RssFeedParseException("Feed has no root element")
        val rootName = localName(root).lowercase(Locale.ROOT)
        val rawItems = when (rootName) {
            "rss" -> {
                val channel = directChildren(root).firstOrNull { localName(it).equals("channel", true) }
                    ?: root
                directChildren(channel).filter { localName(it).equals("item", true) }
            }
            "rdf" -> directChildren(root).filter { localName(it).equals("item", true) }
            "feed" -> directChildren(root).filter { localName(it).equals("entry", true) }
            else -> throw RssFeedParseException("Unsupported feed root: $rootName")
        }

        if (rawItems.size > MAX_ITEMS) {
            throw RssFeedParseException("Feed exceeds the $MAX_ITEMS item limit")
        }

        return rawItems.mapNotNull { item ->
            val isAtom = localName(root).equals("feed", true)
            val link = if (isAtom) {
                directChildren(item)
                    .filter { localName(it).equals("link", true) }
                    .firstOrNull {
                        val rel = it.getAttribute("rel")
                        rel.isBlank() || rel == "alternate"
                    }
                    ?.getAttribute("href")
                    ?.trim()
            } else {
                childText(item, "link")
            }

            val title = childText(item, "title")
            if (link.isNullOrBlank() || title.isNullOrBlank()) return@mapNotNull null

            val guid = childText(item, "guid")
                ?: childText(item, "id")
            val description = childText(item, "description")
                ?: childText(item, "summary")
                ?: childText(item, "content")
            val published = when {
                isAtom -> childText(item, "published")
                rootName == "rdf" -> childTextByNamespace(
                    item,
                    "date",
                    "http://purl.org/dc/elements/1.1/"
                )
                else -> childText(item, "pubDate")
            }
            val updated = if (isAtom) childText(item, "updated") else null

            ParsedFeedItem(
                guid = guid?.takeIf { it.isNotBlank() },
                link = link,
                title = title,
                description = description?.takeIf { it.isNotBlank() },
                publishedAt = parseInstant(published),
                updatedAt = parseInstant(updated)
            )
        }
    }

    private fun parseInstant(value: String?): Instant? {
        if (value.isNullOrBlank()) return null
        val candidate = value.trim()
        return try {
            Instant.parse(candidate)
        } catch (_: Exception) {
            try {
                OffsetDateTime.parse(candidate, DateTimeFormatter.ISO_DATE_TIME).toInstant()
            } catch (_: Exception) {
                try {
                    ZonedDateTime.parse(candidate, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    private fun childText(parent: Element, name: String): String? =
        directChildren(parent)
            .firstOrNull { localName(it).equals(name, true) }
            ?.textContent
            ?.trim()

    private fun childTextByNamespace(parent: Element, name: String, namespace: String): String? =
        directChildren(parent)
            .firstOrNull {
                localName(it).equals(name, true) && it.namespaceURI == namespace
            }
            ?.textContent
            ?.trim()

    private fun directChildren(parent: Node): List<Element> {
        val result = mutableListOf<Element>()
        val children = parent.childNodes
        for (index in 0 until children.length) {
            val child = children.item(index)
            if (child is Element) result += child
        }
        return result
    }

    private fun localName(element: Element): String =
        element.localName ?: element.tagName.substringAfter(':')
}
