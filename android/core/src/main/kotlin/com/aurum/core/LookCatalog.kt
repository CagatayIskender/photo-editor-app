package com.aurum.core

import kotlinx.serialization.Serializable
import java.text.Normalizer

/** The full set of looks and collections, loaded from `catalog.json`. */
@Serializable
data class LookCatalog(
    val version: Int = 1,
    val collections: List<LookCollection>,
    val looks: List<LookRecipe>,
    /** Ids of looks that left the catalogue, each with the look that opens in its place. */
    val retired: Map<String, String> = emptyMap(),
) {
    sealed class LoadError(message: String) : Exception(message) {
        data class DuplicateLookID(val id: String) : LoadError("Duplicate look id $id")
        data class UnknownCollection(val lookID: String, val collection: String) :
            LoadError("Look $lookID is in unknown collection $collection")
    }

    /** Checks ids are unique and every look belongs to a known collection. */
    fun validate() {
        val seen = HashSet<String>()
        val collectionIDs = collections.map { it.id }.toSet()
        for (look in looks) {
            if (!seen.add(look.id)) throw LoadError.DuplicateLookID(look.id)
            if (look.collection !in collectionIDs) throw LoadError.UnknownCollection(look.id, look.collection)
        }
    }

    private val byId: Map<String, LookRecipe> by lazy { looks.associateBy { it.id } }

    /** The look with [id], or the one that replaced it. Saved edits may name looks that have left the catalogue. */
    fun look(id: String): LookRecipe? = byId[id] ?: retired[id]?.let(byId::get)

    /** The id [id] goes by today. */
    fun currentID(id: String): String = look(id)?.id ?: id

    /** [application] under its look's id of today, so lists can mark it. */
    fun current(application: LookApplication): LookApplication = application.copy(lookID = currentID(application.lookID))

    fun looks(collectionID: String): List<LookRecipe> = looks.filter { it.collection == collectionID }

    /** The look [offset] places from [lookID] within its collection, wrapping. */
    fun neighbour(lookID: String, offset: Int): LookRecipe? {
        val current = look(lookID) ?: return null
        val siblings = looks(current.collection)
        val index = siblings.indexOfFirst { it.id == current.id }
        if (index < 0 || siblings.isEmpty()) return null
        val count = siblings.size
        return siblings[((index + offset) % count + count) % count]
    }

    /** Ranks looks against a query: name matches above collection and tag matches. */
    fun search(query: String): List<LookRecipe> {
        val terms = expand(query)
        if (terms.isEmpty()) return looks
        val names = HashMap<String, String>()
        for (c in collections) names.putIfAbsent(c.id, folded(c.name))
        return looks.mapNotNull { look ->
            val name = folded(look.name)
            val collection = names[look.collection] ?: folded(look.collection)
            val tags = look.tags.map(::folded)
            var score = 0
            for (term in terms) {
                if (name.contains(term)) score += 3
                if (collection.contains(term)) score += 2
                if (tags.any { it.contains(term) }) score += 1
            }
            if (score > 0) look to score else null
        }.sortedWith(compareByDescending<Pair<LookRecipe, Int>> { it.second }.thenBy { it.first.name })
            .map { it.first }
    }

    companion object {
        fun decode(json: String): LookCatalog {
            val catalog = AurumJson.format.decodeFromString(serializer(), json)
            catalog.validate()
            return catalog
        }

        /** Words that should find each other, e.g. "90s" finds "retro". */
        val synonyms: Map<String, List<String>> = linkedMapOf(
            "90s" to listOf("retro", "vhs", "camcorder"),
            "y2k" to listOf("2000s", "chrome", "glossy"),
            "warm" to listOf("golden", "sunlit", "amber"),
            "cool" to listOf("blue", "cold", "frost"),
            "bw" to listOf("monochrome", "black and white", "noir"),
            "sparkle" to listOf("glitter", "bling", "diamond", "shimmer"),
            "dreamy" to listOf("haze", "soft", "glow"),
            "moody" to listOf("dark", "noir", "shadow"),
            "film" to listOf("analog", "35mm", "grain"),
            // Turkish words people type; look names and tags are English.
            "sıcak" to listOf("warm", "golden"),
            "soğuk" to listOf("cool", "cold"),
            "siyah" to listOf("bw"),
            "beyaz" to listOf("bw"),
            "sinematik" to listOf("cinematic", "movie"),
            "gece" to listOf("night"),
            "yumuşak" to listOf("soft"),
            "gren" to listOf("grain"),
            "mavi" to listOf("blue"),
            "yeşil" to listOf("green"),
            "pastel" to listOf("pastel"),
            "canlı" to listOf("vivid"),
            "yaz" to listOf("summer"),
            "kış" to listOf("winter"),
            "sonbahar" to listOf("autumn"),
            "ışıltı" to listOf("sparkle"),
            "parıltı" to listOf("glow", "sparkle"),
            "karanlık" to listOf("dark", "moody"),
            "kaset" to listOf("tape", "vhs"),
            "seyahat" to listOf("travel"),
            "portre" to listOf("portrait", "skin"),
        )

        private val marks = Regex("\\p{M}+")

        /** Fold before splitting words so the dot in İ never cuts a word in two. */
        private fun folded(text: String): String {
            val lower = text.lowercase()
            if (lower.all { it.code < 128 }) return lower
            return Normalizer.normalize(lower, Normalizer.Form.NFD).replace(marks, "").replace('ı', 'i')
        }

        // Different spellings can fold to the same key. Keep all their synonyms.
        private val searchWords = synonyms.map { folded(it.key) to it.value.map(::folded) }

        internal fun expand(query: String): List<String> {
            val base = folded(query).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
            val out = base.toMutableList()
            for (word in base) {
                for ((key, values) in searchWords) {
                    if (key == word) out.addAll(values)
                    if (word in values) out.add(key)
                }
            }
            val seen = HashSet<String>()
            return out.filter { seen.add(it) }
        }
    }
}
