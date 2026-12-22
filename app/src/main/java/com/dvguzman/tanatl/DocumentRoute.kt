package com.dvguzman.tanatl

import java.util.Base64
import java.util.UUID

/** An Android picker grant has its own namespace. Removing a unit invalidates its old URIs. */
internal data class DocumentRoute(val grant: String, val parts: List<String> = emptyList()) {
    fun id(): String = (listOf(grant) + parts.map {
        Base64.getUrlEncoder().withoutPadding().encodeToString(checkedSegment(it).toByteArray())
    }).joinToString(":")

    fun contains(child: DocumentRoute): Boolean = grant == child.grant && child.parts.size > parts.size &&
        child.parts.take(parts.size) == parts

    companion object {
        fun parse(id: String): DocumentRoute {
            require(id.length in 36..16384)
            val pieces = id.split(':',limit=67)
            require(pieces.size <= 65 && UUID.fromString(pieces.first()).toString() == pieces.first())
            val parts = pieces.drop(1).map { encoded ->
                val text = String(Base64.getUrlDecoder().decode(encoded),Charsets.UTF_8)
                require('\uFFFD' !in text)
                checkedSegment(text)
            }
            return DocumentRoute(pieces.first(),parts).also { require(it.id() == id) }
        }
    }
}
