package io.github.ethanscottwalden.colpool.ui.shell

import io.github.ethanscottwalden.colpool.data.model.OptionItem
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull

class PersonTextTest {
    @Test fun initialsFromFirstAndLast() = assertEquals("JR", PersonText.initials("jordan", "Reyes"))

    @Test fun initialsIgnoreBlanksAndSpaces() {
        assertEquals("A", PersonText.initials(" ana", "  "))
        assertEquals("R", PersonText.initials(null, "reyes"))
    }

    @Test fun initialsAreAQuestionMarkWithoutAName() {
        assertEquals("?", PersonText.initials(null, null))
        assertEquals("?", PersonText.initials("", " "))
    }

    @Test fun subtitleJoinsYearAndMajor() = assertEquals("Junior · Nursing", PersonText.subtitle("Junior", "Nursing"))

    @Test fun subtitleWithOneFieldHasNoSeparator() {
        assertEquals("Junior", PersonText.subtitle("Junior", null))
        assertEquals("Nursing", PersonText.subtitle(null, " Nursing "))
        assertEquals("Junior", PersonText.subtitle("Junior", ""))
    }

    @Test fun subtitleIsNullWithNeither() {
        assertNull(PersonText.subtitle(null, null))
        assertNull(PersonText.subtitle(" ", ""))
    }

    @Test fun labelFindsTheOptionOrNull() {
        val list = listOf(OptionItem("junior", "Junior"))
        assertEquals("Junior", PersonText.label(list, "junior"))
        assertNull(PersonText.label(list, "gone"))
        assertNull(PersonText.label(list, null))
    }
}
