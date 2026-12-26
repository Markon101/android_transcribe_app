package dev.notune.transcribe

import dev.notune.transcribe.dictation.PersonalDictionary.normalize
import dev.notune.transcribe.dictation.PersonalDictionary.review
import org.junit.Assert.*
import org.junit.Test

class DictionaryTest {
    @Test fun reviewIsExplicitAndPreservesSurroundingText() {
        val source = "Take the train to Cedarherst, then walk."
        val match = review(source, "Cedarhurst\nHexagon")!!
        assertEquals("Cedarherst", match.heard)
        assertEquals(source, match.resolve(false))
        assertEquals("Take the train to Cedarhurst, then walk.", match.resolve(true))
    }

    @Test fun spokenAliasCanPreserveSymbols() {
        val match = review("Use See plus plus!", "see plus plus = C++")!!
        assertEquals("Use C++!", match.resolve(true))
        assertNull(review("use C++", "C++"))
        assertNull(review("I see plus", "see plus plus = C++"))
        assertNull(review("see plus plus and see plus plus", "see plus plus = C++"))
    }

    @Test fun uncertainMatchesStayVerbatim() {
        assertNull(review("in Cedarherst", "Cedarhurst\nCedarharst"))
        assertNull(review("in Cedarherst or Cedarherst", "Cedarhurst"))
        assertNull(review("There are no words here.", "amoxicillin\nmetformin"))
        assertNull(review("Cedarhurst", "Cedarhurst"))
        assertNull(review("", "Cedarhurst"))
        assertNull(review("Cedarherst", ""))
    }

    @Test fun dontChangeNumbersOrCrossSentenceBoundaries() {
        assertNull(review("12345678", "12345679"))
        assertNull(review("Model1234", "Model1235"))
        assertNull(review("micro. Scope", "microscope"))
        assertEquals("Use microscope now.", review("Use micro scope now.", "microscope")!!.resolve(true))
    }

    @Test fun explicitAliasWinsRegardlessOfOrder() {
        val list = "Hexagon\nsee plus plus = C++"
        assertEquals("Hexagon uses C++.", review("Hexagon uses see plus plus.", list)!!.resolve(true))
        assertEquals("C++ uses Hexagon.", review("see plus plus uses Hexagon.", list)!!.resolve(true))
    }

    @Test fun preserveNegationAndUnitTokens() {
        val source = "No Cedarherst 10 mg"
        val result = review(source, "Cedarhurst")!!
        assertEquals("No Cedarhurst 10 mg", result.resolve(true))
        assertNull(normalize("bad!alias = test"))
    }

    @Test fun dictionaryBounds() {
        assertEquals("Cedarhurst\nsee plus plus = C++", normalize(" Cedarhurst \nCedarhurst\nsee  plus plus=C++ "))
        assertNull(normalize("see plus plus = C++\nsee plus plus = C"))
        assertNull(normalize("left = "))
        assertNull(normalize("a".repeat(65)))
        assertNull(normalize((0..128).joinToString("\n") { "Word$it" }))
        assertNull(review("x ".repeat(200), "x = example"))
    }
}
