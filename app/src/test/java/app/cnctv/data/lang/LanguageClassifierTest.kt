package app.cnctv.data.lang

import org.junit.Assert.assertEquals
import org.junit.Test

class LanguageClassifierTest {

    private val rulesJson = """
        {
          "discovery channel": ["Hindi", "English", "Bengali", "Telugu", "Tamil"],
          "aaj tak": ["Hindi"]
        }
    """.trimIndent()

    @Test
    fun returns_mapped_multi_languages_for_known_channel() {
        val classifier = LanguageClassifier(rulesJson)
        assertEquals(
            listOf("Hindi", "English", "Bengali", "Telugu", "Tamil"),
            classifier.classify("  Discovery   Channel ", "Infotainment")
        )
    }

    @Test
    fun infers_language_from_channel_name_keywords_for_unknown_channels() {
        val classifier = LanguageClassifier(rulesJson)
        assertEquals(listOf("Tamil"), classifier.classify("New Sun Tamil HD", "Entertainment"))
        assertEquals(listOf("Marathi"), classifier.classify("Lokmat Marathi News", "News"))
        assertEquals(listOf("Telugu"), classifier.classify("Tollywood Telugu Plus", "Movies"))
    }

    @Test
    fun falls_back_to_others_when_language_cannot_be_determined() {
        val classifier = LanguageClassifier(rulesJson)
        assertEquals(listOf("Others"), classifier.classify("Brand New Mystery TV", "Entertainment"))
    }
}
