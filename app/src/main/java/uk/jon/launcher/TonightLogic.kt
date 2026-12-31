package uk.jon.launcher

// The Tonight feature's sums and text reading. No Android in this file, so it can be tested on its own.

const val MAX_PICKS = 5

/** Votes so far (each is an index into the shortlist): the count for each title, and who leads. */
data class Tally(val counts: List<Int>, val leaders: List<Int>)

fun tally(votes: List<Int>, titles: Int): Tally {
    val counts = List(titles) { i -> votes.count { it == i } }
    val top = counts.maxOrNull() ?: 0
    return Tally(counts, if (top == 0) emptyList() else counts.indices.filter { counts[it] == top })
}

/** Which columns hold the best number in a row. Nothing is "best" when only one title has a number, or all tie. */
fun bestOf(values: List<Double?>): List<Boolean> {
    val known = values.filterNotNull()
    val top = known.maxOrNull()
    if (top == null || known.size < 2 || known.all { it == top }) return values.map { false }
    return values.map { it == top }
}

/** "94%" is 94, "7.4" is 7.4, anything else null. */
fun scoreNumber(s: String?): Double? = s?.let { Regex("""^\s*(\d+(?:\.\d+)?)""").find(it)?.groupValues?.get(1)?.toDoubleOrNull() }

/**
 * The same film or series, even when picked from two different rows: watchlist tiles only know the IMDb id
 * and Trending tiles only the TMDB id, so with no id in common it goes by the name.
 */
fun sameTitle(
    typeA: String, tmdbA: Int?, imdbA: String?, nameA: String,
    typeB: String, tmdbB: Int?, imdbB: String?, nameB: String,
): Boolean = when {
    typeA != typeB -> false
    imdbA != null && imdbB != null -> imdbA == imdbB
    tmdbA != null && tmdbB != null -> tmdbA == tmdbB
    else -> nameA.trim().equals(nameB.trim(), ignoreCase = true)
}

/** Something worth looking at in a picture: how far across it is (0 to 1), and how much it matters. */
data class Interest(val x: Float, val weight: Float)

/**
 * Where to centre a door on its picture, from 0 (left) to 1 (right): the spot with the most of interest within
 * [window] (a closed door's share of the picture), or the middle when there's nothing to go on.
 */
fun focalPoint(interests: List<Interest>, window: Float): Float {
    fun near(x: Float) = interests.filter { kotlin.math.abs(it.x - x) <= window / 2 }
    val best = interests.maxByOrNull { c -> near(c.x).sumOf { it.weight.toDouble() } } ?: return 0.5f
    val group = near(best.x)
    val total = group.sumOf { it.weight.toDouble() }
    if (total <= 0) return 0.5f
    return (group.sumOf { (it.x * it.weight).toDouble() } / total).toFloat().coerceIn(0f, 1f)
}

/** How far to slide a [picture]-wide picture behind a [door]-wide opening so [focal] is centred, with no gap at either side. */
fun doorSlide(picture: Float, door: Float, focal: Float): Float =
    if (door >= picture) 0f else (door / 2 - focal * picture).coerceIn(door - picture, 0f)

/** Whether a colour could be skin, light or dark (the usual YCbCr ranges). */
fun looksLikeSkin(argb: Int): Boolean {
    val r = argb shr 16 and 0xFF
    val g = argb shr 8 and 0xFF
    val b = argb and 0xFF
    val y = 0.299 * r + 0.587 * g + 0.114 * b
    val cb = 128 - 0.169 * r - 0.331 * g + 0.5 * b
    val cr = 128 + 0.5 * r - 0.419 * g - 0.081 * b
    return y > 40 && cb in 77.0..127.0 && cr in 135.0..173.0
}

data class LetterboxdScore(val average: String, val count: String?)

/** The line Stremboxd shows on a film: "4.1 / 5 · 45.2K ratings". */
fun parseLetterboxdLine(description: String): LetterboxdScore? =
    Regex("""^(\d(?:\.\d)?) / 5(?:\s*·\s*([\d.,]+[KM]?) ratings?)?""", RegexOption.MULTILINE).find(description)
        ?.let { LetterboxdScore(it.groupValues[1], it.groupValues[2].ifEmpty { null }) }

data class FriendRating(val name: String, val rating: Double)

/** A film in Stremboxd's friends list: "Liked Rated ★★★½ by Asha on 2026-12-01". */
fun parseFriendLine(description: String): FriendRating? {
    val hit = Regex("""Rated (★*)(½?)☆* by (.+?)(?: on (\d{4}-\d{2}-\d{2}))?$""").find(description.lineSequence().first()) ?: return null
    val rating = hit.groupValues[1].length + if (hit.groupValues[2].isEmpty()) 0.0 else 0.5
    return if (rating > 0 && rating <= 5) FriendRating(hit.groupValues[3].trim().take(40), rating) else null
}

/** 3.5 is "★★★½". */
fun stars(rating: Double): String = "★".repeat(rating.toInt()) + if (rating % 1 >= 0.5) "½" else ""

/** Up to [limit] finer genres from TMDB's keywords, most telling first. Skips any that only repeat a main genre. */
fun stylesFrom(keywords: List<String>, genres: List<String>, limit: Int = 4): List<String> {
    val said = genres.map { it.lowercase() }.toSet()
    return keywords.mapNotNull { StyleLookup[it.trim().lowercase()] }.distinct().sorted()
        .map { Styles[it][0] }.filter { it.lowercase() !in said }.take(limit)
}

// The same list as Multi-Story's src/lib/subgenres.ts: each label, then the TMDB keywords that mean it.
// Order matters: the first ones say most about what kind of film it is.
private val Styles: List<List<String>> = listOf(
    // Crime and mystery
    listOf("Whodunnit", "whodunit", "whodunnit", "murder mystery", "locked room mystery"),
    listOf("Neo-noir", "neo-noir", "neo noir", "tech noir"),
    listOf("Film noir", "film noir"),
    listOf("Giallo", "giallo"),
    listOf("Heist", "heist", "heist movie", "bank heist", "bank robbery", "caper"),
    listOf("Gangster", "gangster", "mafia", "organized crime", "mobster", "yakuza", "cosa nostra"),
    listOf("Serial killer", "serial killer"),
    listOf("Police procedural", "police procedural"),
    listOf("Courtroom", "courtroom", "courtroom drama", "legal drama", "legal thriller"),
    listOf("Prison", "prison", "prison escape", "prison break"),
    listOf("True crime", "true crime"),
    // Thriller
    listOf("Psychological thriller", "psychological thriller"),
    listOf("Erotic thriller", "erotic thriller"),
    listOf("Political thriller", "political thriller"),
    listOf("Spy", "spy", "espionage", "secret agent", "spy thriller"),
    listOf("Conspiracy", "conspiracy", "conspiracy theory", "paranoid thriller"),
    listOf("Revenge", "revenge", "vigilante"),
    listOf("Home invasion", "home invasion"),
    // Horror
    listOf("Folk horror", "folk horror"),
    listOf("Body horror", "body horror"),
    listOf("Slasher", "slasher"),
    listOf("Psychological horror", "psychological horror"),
    listOf("Supernatural horror", "supernatural horror", "demonic possession", "exorcism", "possession"),
    listOf("Gothic", "gothic", "gothic horror", "gothic romance"),
    listOf("Cosmic horror", "cosmic horror", "lovecraftian"),
    listOf("Haunted house", "haunted house", "haunting", "ghost story"),
    listOf("Zombie", "zombie", "zombie apocalypse"),
    listOf("Vampire", "vampire"),
    listOf("Werewolf", "werewolf"),
    listOf("Found footage", "found footage"),
    listOf("Creature feature", "creature feature", "monster movie", "killer shark"),
    listOf("Horror comedy", "horror comedy", "comedy horror"),
    // Science fiction and fantasy
    listOf("Space opera", "space opera"),
    listOf("Cyberpunk", "cyberpunk"),
    listOf("Dystopia", "dystopia", "dystopian future", "totalitarian regime"),
    listOf("Post-apocalyptic", "post-apocalyptic future", "post-apocalyptic", "post apocalyptic"),
    listOf("Time travel", "time travel"),
    listOf("Time loop", "time loop"),
    listOf("Multiverse", "multiverse", "parallel universe", "parallel worlds"),
    listOf("Artificial intelligence", "artificial intelligence (a.i.)", "artificial intelligence", "android", "robot"),
    listOf("Alien invasion", "alien invasion"),
    listOf("First contact", "first contact", "alien contact"),
    listOf("Steampunk", "steampunk"),
    listOf("Kaiju", "kaiju", "giant monster"),
    listOf("Superhero", "superhero", "superhero team", "based on comic"),
    listOf("Sword and sorcery", "sword and sorcery", "high fantasy", "epic fantasy"),
    listOf("Fairy tale", "fairy tale", "based on fairy tale"),
    listOf("Magical realism", "magic realism", "magical realism"),
    listOf("Mythology", "mythology", "greek mythology", "norse mythology", "folklore"),
    // Comedy
    listOf("Dark comedy", "dark comedy", "black comedy", "gallows humor"),
    listOf("Romantic comedy", "romantic comedy", "romcom", "rom-com"),
    listOf("Screwball", "screwball comedy", "screwball"),
    listOf("Satire", "satire", "social satire", "political satire"),
    listOf("Mockumentary", "mockumentary"),
    listOf("Spoof", "spoof", "parody"),
    listOf("Slapstick", "slapstick comedy", "slapstick"),
    listOf("Farce", "farce"),
    listOf("Buddy comedy", "buddy comedy", "buddy movie", "buddy cop"),
    listOf("Stoner comedy", "stoner", "stoner comedy"),
    listOf("Absurdist", "absurdism", "absurdist", "absurd"),
    listOf("Surreal", "surrealism", "surreal"),
    // Drama and romance
    listOf("Coming of age", "coming of age", "coming-of-age"),
    listOf("Period drama", "period drama", "costume drama", "historical drama"),
    listOf("Biopic", "biography", "biopic"),
    listOf("Based on a true story", "based on true story", "based on a true story", "based on real events"),
    listOf("Melodrama", "melodrama"),
    listOf("Family drama", "family drama", "dysfunctional family"),
    listOf("Love triangle", "love triangle"),
    listOf("Forbidden love", "forbidden love"),
    listOf("LGBTQ+", "lgbt", "lgbtq", "gay theme", "lesbian relationship", "queer"),
    listOf("High school", "high school"),
    listOf("Road movie", "road movie", "road trip"),
    listOf("Sports drama", "sports", "sports drama", "boxing", "underdog"),
    listOf("Political drama", "political drama", "politics"),
    listOf("Workplace", "workplace", "workplace comedy"),
    // Action, war and western
    listOf("Martial arts", "martial arts", "kung fu", "wuxia"),
    listOf("Swashbuckler", "swashbuckler", "pirate"),
    listOf("Survival", "survival", "wilderness survival"),
    listOf("Disaster", "disaster", "disaster movie", "natural disaster"),
    listOf("Car chases", "car chase", "street race", "car race"),
    listOf("Hitman", "hitman", "assassin"),
    listOf("Spaghetti western", "spaghetti western"),
    listOf("Neo-western", "neo-western", "contemporary western"),
    listOf("Anti-war", "anti war", "anti-war"),
    listOf("World War II", "world war ii"),
    listOf("World War I", "world war i"),
    listOf("Epic", "epic", "historical epic"),
    // Form and occasion
    listOf("Musical", "musical", "movie musical", "based on musical"),
    listOf("Concert film", "concert film", "concert"),
    listOf("Anthology", "anthology", "anthology film"),
    listOf("Ensemble", "ensemble cast"),
    listOf("Stop motion", "stop motion", "claymation"),
    listOf("Anime", "anime"),
    listOf("Adult animation", "adult animation"),
    listOf("Silent film", "silent film"),
    listOf("Christmas", "christmas", "christmas movie"),
    listOf("Feel-good", "feel good", "feel-good", "heartwarming"),
    listOf("Cult film", "cult film", "cult classic"),
)

private val StyleLookup: Map<String, Int> =
    Styles.flatMapIndexed { rank, words -> words.drop(1).map { it to rank } }.toMap()
