package com.dvguzman.tanatl

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class DocumentRouteTest {
    private val root = DocumentRoute(UUID.randomUUID().toString())
    @Test fun selectorGrantsAreIndependentAndPathAware() {
        val folder = root.copy(parts=listOf("Películas"))
        val child = folder.copy(parts=folder.parts+"Guía + 20%.pdf")
        assertEquals(root,DocumentRoute.parse(root.id()))
        assertEquals(child,DocumentRoute.parse(child.id()))
        assertTrue(root.contains(child))
        assertTrue(folder.contains(child))
        assertFalse(folder.contains(folder))
        assertFalse(folder.contains(root))
        assertFalse(folder.contains(root.copy(parts=listOf("Películas extra","Guía + 20%.pdf"))))
        assertFalse(folder.contains(child.copy(grant=UUID.randomUUID().toString())))
    }
    @Test fun malformedEscapesAndAliasesDoNotResolve() {
        for (id in listOf("no-uuid",root.id()+":",root.id()+":Li4",root.id()+":Lw",root.id()+":YQ==",
            root.id()+":AA",root.id()+":YA:Li4",root.id()+":YQ".repeat(65))) {
            assertThrows(IllegalArgumentException::class.java) { DocumentRoute.parse(id) }
        }
    }
}
