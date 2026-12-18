package app.cnctv.data.lang

import org.json.JSONObject

class LanguageClassifier(rulesJson: String) {

    private val exactRules: Map<String, List<String>>

    init {
        val root = JSONObject(rulesJson)
        val map = HashMap<String, List<String>>(root.length())
        val keys = root.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val arr = root.optJSONArray(key) ?: continue
            val langs = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val lang = arr.optString(i, "").trim()
                if (lang.isNotEmpty()) langs.add(lang)
            }
            if (langs.isNotEmpty()) {
                map[normalizeKey(key)] = langs
            }
        }
        exactRules = map
    }

    fun hasExactRule(name: String): Boolean {
        val key = normalizeKey(name)
        if (key in exactRules) return true
        val stripped = key.replace(SUFFIX_REGEX, "").trim()
        return stripped.isNotEmpty() && stripped in exactRules
    }

    fun classify(name: String, category: String): List<String> {
        val key = normalizeKey(name)
        exactRules[key]?.let { return it }

        // Strip trailing Digital / HD / Plus suffixes to match known base channels
        val stripped = key
            .replace(SUFFIX_REGEX, "")
            .trim()
        if (stripped.isNotEmpty()) {
            exactRules[stripped]?.let { return it }
        }

        for ((pattern, lang) in KEYWORD_RULES) {
            if (pattern.containsMatchIn(key)) {
                return listOf(lang)
            }
        }

        if (category.equals("Educational", ignoreCase = true) &&
            (key.contains("swayam") || key.contains("vidya"))
        ) {
            return listOf("Hindi", "English")
        }

        return listOf("Others")
    }

    companion object {
        private val WHITESPACE_REGEX = Regex("\\s+")
        private val SUFFIX_REGEX = Regex("\\b(digital|hd\\+?|sd)\\b")

        private val KEYWORD_RULES = listOf(
            Regex("\\b(tamil|tamizh|thirai|seithigal|thanthi|puthiya|kalaignar|jaya|polimer|vijay)\\b") to "Tamil",
            Regex("\\b(telugu|cinemalu|maa|etv|gemini|sakshi|ntv|abn|v6)\\b") to "Telugu",
            Regex("\\b(kannada|suvarna|udaya|chandana|siri|kasturi)\\b") to "Kannada",
            Regex("\\b(malayalam|asianet|mazhavil|manorama|kairali|mathrubhumi|surya|keralam|amrita|kaumudy)\\b") to "Malayalam",
            Regex("\\b(marathi|pravah|majha|taas|saam|lokshahi|pudhari|talkies)\\b") to "Marathi",
            Regex("\\b(bengali|bangla|jalsha|ananda|ghanta|aath|kolkata|rupashi|sangeet bangla)\\b") to "Bengali",
            Regex("\\b(gujarati|gujarat|asmita|girnar|kalak|sandesh|mantavya|vande gujarat)\\b") to "Gujarati",
            Regex("\\b(punjabi|panjab|punjab|sanjha|ptc|tashan|pitaara|balle)\\b") to "Punjabi",
            Regex("\\b(odia|oriya|kalinga|kanak|tarang|sarthak|otv|prameya|alankar|kiran)\\b") to "Odia",
            Regex("\\b(bhojpuri|biskope|mahua|anjan)\\b") to "Bhojpuri",
            Regex("\\b(assamese|assam|asom|prag|pratidin|jonack|rang|ramdhenu)\\b") to "Assamese",
            Regex("\\b(urdu|kashir|munsif|salaam|tehzeeb)\\b") to "Urdu",
            Regex("\\b(haryanvi)\\b") to "Haryanvi",
            Regex("\\b(nepali|nepal)\\b") to "Nepali",
            Regex("\\b(hindi|bharat|aaj tak|khabar|samachar|bhakti|aagam|sanskar|satsang|utsav|bharatvarsh|navbharat)\\b") to "Hindi",
            Regex("\\b(english|cnn|bbc|wion|bloomberg|aljazeera|al jazeera|euronews|france 24|nhk|eurosport|movies now|mnx|romedy|pix)\\b") to "English"
        )

        fun normalizeKey(raw: String): String =
            raw.lowercase().replace(WHITESPACE_REGEX, " ").trim()
    }
}
