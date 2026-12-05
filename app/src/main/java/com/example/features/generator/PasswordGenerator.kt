package com.example.features.generator

import android.content.Context
import java.security.SecureRandom
import java.util.Locale
import kotlin.math.log2

data class PasswordOptions(
    val length: Int = 20,
    val includeUppercase: Boolean = true,
    val includeLowercase: Boolean = true,
    val includeNumbers: Boolean = true,
    val includeSymbols: Boolean = true
)

data class PassphraseOptions(
    val wordCount: Int = 6,
    val separator: String = "-",
    val capitalize: Boolean = true,
    val includeNumber: Boolean = false
)

enum class PasswordStrengthLabel(val label: String) {
    WEAK("Weak"),
    FAIR("Fair"),
    STRONG("Strong"),
    VERY_STRONG("Very Strong")
}

data class PasswordStrengthEstimate(
    val entropyBits: Double,
    val label: PasswordStrengthLabel
)

object PasswordGenerator {

    private const val UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private const val LOWER = "abcdefghijklmnopqrstuvwxyz"
    private const val NUMBERS = "0123456789"
    private const val SYMBOLS = "!@#$%^&*()-_=+[]{};:,.<>?"

    private val secureRandom = SecureRandom()
    const val EFF_WORDLIST_ASSET_NAME = "eff_large_wordlist.txt"

    @Volatile
    private var loadedEffWords: List<String>? = null

    fun loadEffWordListFromAssets(context: Context): Int {
        val parsed = runCatching {
            context.assets.open(EFF_WORDLIST_ASSET_NAME).bufferedReader().useLines { lines ->
                parseWordListLines(lines)
            }
        }.getOrNull()
        if (parsed != null && parsed.size >= 100) {
            loadedEffWords = parsed
            return parsed.size
        }
        return PASSPHRASE_WORDS.size
    }

    internal fun parseWordListLines(lines: Sequence<String>): List<String> {
        return lines.mapNotNull { rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return@mapNotNull null
            // Support Diceware format ("11111\tword" or "11111 word") and plain one-word-per-line
            val tokens = trimmed.split('\t', ' ').filter { it.isNotBlank() }
            val candidate = when {
                tokens.size >= 2 && tokens.first().all { it.isDigit() } -> tokens[1]
                tokens.size == 1 -> tokens[0]
                else -> tokens.lastOrNull()
            }?.trim()?.lowercase(Locale.US)
            candidate?.takeIf { it.isNotEmpty() && it.any { ch -> ch.isLetter() } }
        }.distinct().toList()
    }

    fun activeWordList(customWordList: List<String>? = null): List<String> {
        return customWordList?.takeIf { it.isNotEmpty() }
            ?: loadedEffWords?.takeIf { it.isNotEmpty() }
            ?: PASSPHRASE_WORDS
    }

    internal val PASSPHRASE_WORDS: List<String> = listOf(
        "acorn", "active", "adapt", "adobe", "aerial", "agate", "agent", "agree",
        "ahead", "alder", "alert", "alibi", "align", "alloy", "almond", "alpine",
        "amber", "amble", "anchor", "angel", "angle", "anise", "annual", "anvil",
        "apricot", "apron", "arbor", "arcade", "arch", "arctic", "ardent", "arena",
        "argon", "arise", "armor", "aroma", "arrow", "aspen", "asset", "atlas",
        "atom", "attic", "audio", "aurora", "author", "autumn", "avalanche", "avenue",
        "aviator", "awake", "award", "axiom", "azalea", "azure", "bacon", "badge",
        "badger", "baffle", "bagel", "bakery", "balance", "balcony", "bamboo", "banjo",
        "banner", "banyan", "barley", "barn", "barrel", "basalt", "basin", "basket",
        "beacon", "beaver", "belfry", "berry", "beryl", "beyond", "bicycle", "birch",
        "bison", "blade", "blanket", "blazer", "blimp", "blizzard", "blossom", "bluejay",
        "bobcat", "bonfire", "bonsai", "border", "boulder", "bounce", "bounty", "bracket",
        "bramble", "branch", "brandy", "brave", "breeze", "briar", "brick", "bridge",
        "bright", "brisk", "bronze", "brook", "brush", "bubble", "bucket", "buckeye",
        "budget", "buffalo", "builder", "bullet", "bundle", "bunker", "buoy", "burrow",
        "butter", "button", "cabana", "cabin", "cable", "cactus", "cadet", "calico",
        "calm", "camel", "camera", "camper", "canal", "canary", "candle", "candy",
        "canine", "canyon", "capable", "cape", "capsule", "captain", "caravan", "carbon",
        "cardinal", "cargo", "caribou", "carpet", "carrot", "carve", "cascade", "cashew",
        "castle", "catalog", "catch", "catnip", "cavern", "cedar", "celery", "cello",
        "cement", "census", "center", "ceramic", "chalet", "chalk", "champ", "chance",
        "channel", "chapter", "charger", "charm", "chart", "chase", "check", "cheddar",
        "cheetah", "cherry", "chess", "chestnut", "chime", "chimney", "chipmunk", "chisel",
        "choice", "chord", "chorus", "cider", "cinder", "cinema", "circle", "circuit",
        "citadel", "citrus", "civic", "clarinet", "classic", "clay", "clear", "clever",
        "cliff", "climate", "climb", "clinic", "clipper", "cloak", "clock", "closet",
        "cloud", "clover", "cluster", "coach", "coastal", "cobalt", "cobble", "cocoa",
        "coconut", "coffee", "cogent", "coil", "colony", "column", "comet", "comfort",
        "comic", "comma", "compass", "complex", "concept", "concert", "condor", "conifer",
        "connect", "console", "contour", "control", "convex", "cookie", "copper", "coral",
        "cordial", "cornea", "corner", "cornet", "corona", "corral", "cosmic", "cotton",
        "cougar", "council", "counter", "country", "county", "couple", "courier", "course",
        "court", "cove", "covert", "coyote", "cradle", "craft", "crane", "crater",
        "crayon", "cream", "create", "credit", "creek", "crest", "cricket", "crimson",
        "crisp", "critic", "crocus", "croquet", "crown", "cruise", "crumb", "crunch",
        "crust", "crystal", "cubicle", "cuckoo", "cupboard", "curate", "curfew", "curious",
        "current", "curtain", "curve", "cushion", "custom", "cycle", "cylinder", "cypress",
        "dagger", "dahlia", "daily", "dairy", "daisy", "dancer", "dandelion", "dapper",
        "daring", "dart", "dash", "dawn", "daybreak", "beaconed", "decent", "decimal",
        "decoy", "deep", "deer", "defend", "define", "degree", "delay", "delta",
        "deluge", "deluxe", "denim", "dental", "depend", "deploy", "depot", "depth",
        "derive", "desert", "design", "desk", "detail", "detect", "device", "devote",
        "dewdrop", "diagram", "dial", "diamond", "diary", "diesel", "differ", "digest",
        "digital", "dilute", "dimple", "diner", "dinghy", "dinner", "diode", "diploma",
        "direct", "discus", "disney", "dispatch", "display", "distant", "diver", "divide",
        "dock", "doctor", "dodge", "dogwood", "dollar", "dolphin", "domain", "domino",
        "donate", "donkey", "doodle", "doorway", "dorado", "dormer", "dosage", "double",
        "dove", "down", "draft", "dragon", "drama", "drape", "drawer", "dream",
        "drift", "drill", "drink", "drive", "drizzle", "drone", "droplet", "drum",
        "dryad", "duck", "duet", "duffel", "dugout", "dune", "duplex", "durable",
        "dusk", "dust", "dutiful", "dwarf", "dynamic", "dynamo", "eager", "eagle",
        "early", "earth", "easel", "easter", "echo", "eclipse", "ecology", "economy",
        "eddy", "eden", "edge", "edible", "edict", "editor", "educate", "eel",
        "effect", "effort", "egret", "elder", "elect", "elegant", "element", "elevate",
        "elfin", "elite", "elixir", "elk", "elm", "elude", "embark", "ember",
        "emblem", "embrace", "emerald", "emerge", "emit", "emotion", "empathy", "empire",
        "employ", "enable", "enamel", "enchant", "encore", "ending", "endless", "endorse",
        "energy", "engage", "engine", "enhance", "enigma", "enjoy", "enlist", "enough",
        "enrich", "enroll", "ensure", "enter", "entice", "entire", "entity", "entree",
        "entry", "envoy", "enzyme", "epic", "epoch", "equal", "equator", "equip",
        "era", "erect", "ermine", "erode", "errand", "escape", "escort", "essay",
        "essence", "estate", "esteem", "etch", "ether", "ethic", "evade", "even",
        "event", "ever", "evoke", "evolve", "exact", "exalt", "exam", "exceed",
        "excel", "except", "excess", "excite", "excuse", "exhale", "exhibit", "exile",
        "exist", "exit", "exotic", "expand", "expect", "expert", "expire", "explain",
        "explore", "export", "expose", "express", "extend", "extra", "fabric", "facade",
        "facet", "fact", "factor", "faculty", "fade", "falcon", "falls", "fame",
        "family", "famous", "fancy", "fanfare", "fang", "fantasy", "faraway", "farmer",
        "fashion", "fasten", "fathom", "faucet", "fault", "favor", "fawn", "feast",
        "feather", "feature", "federal", "fedora", "feline", "fellow", "felt", "fennel",
        "fern", "ferret", "ferry", "fertile", "festive", "fetch", "feudal", "fever",
        "fiber", "fiction", "fiddle", "field", "fiesta", "figment", "figure", "filbert",
        "file", "filter", "final", "finance", "finch", "finder", "fine", "finger",
        "finish", "finite", "firefly", "firm", "first", "fiscal", "fisher", "fitness"
    ).distinct()

    fun generate(options: PasswordOptions): String {
        val pools = buildList {
            if (options.includeUppercase) add(UPPER)
            if (options.includeLowercase) add(LOWER)
            if (options.includeNumbers) add(NUMBERS)
            if (options.includeSymbols) add(SYMBOLS)
        }
        require(pools.isNotEmpty()) { "Select at least one character type" }
        val targetLength = options.length.coerceIn(8, 64)

        val chars = ArrayList<Char>(targetLength)
        pools.take(targetLength).forEach { pool ->
            chars.add(pool[secureRandom.nextInt(pool.length)])
        }

        val combinedPool = pools.joinToString(separator = "")
        while (chars.size < targetLength) {
            chars.add(combinedPool[secureRandom.nextInt(combinedPool.length)])
        }

        // Fisher-Yates shuffle using SecureRandom
        for (i in chars.lastIndex downTo 1) {
            val j = secureRandom.nextInt(i + 1)
            val tmp = chars[i]
            chars[i] = chars[j]
            chars[j] = tmp
        }

        return String(chars.toCharArray())
    }

    fun generatePassphrase(
        options: PassphraseOptions,
        wordList: List<String>? = null
    ): String {
        val words = activeWordList(wordList)
        val count = options.wordCount.coerceIn(3, 10)
        val picked = (0 until count).map {
            val raw = words[secureRandom.nextInt(words.size)]
            if (options.capitalize) {
                raw.replaceFirstChar { ch ->
                    if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString()
                }
            } else {
                raw
            }
        }.toMutableList()

        if (options.includeNumber && picked.isNotEmpty()) {
            val idx = secureRandom.nextInt(picked.size)
            picked[idx] = "${picked[idx]}${secureRandom.nextInt(10)}"
        }

        return picked.joinToString(separator = options.separator)
    }

    fun estimatePassphraseStrength(
        options: PassphraseOptions,
        wordList: List<String>? = null
    ): PasswordStrengthEstimate {
        val words = activeWordList(wordList)
        val count = options.wordCount.coerceIn(3, 10)
        var entropy = count * log2(words.size.toDouble())
        if (options.includeNumber) {
            entropy += log2((10 * count).toDouble())
        }
        val label = when {
            entropy < 40.0 -> PasswordStrengthLabel.WEAK
            entropy < 55.0 -> PasswordStrengthLabel.FAIR
            entropy < 75.0 -> PasswordStrengthLabel.STRONG
            else -> PasswordStrengthLabel.VERY_STRONG
        }
        return PasswordStrengthEstimate(entropyBits = entropy, label = label)
    }

    fun estimateStrength(password: String): PasswordStrengthEstimate {
        if (password.isEmpty()) {
            return PasswordStrengthEstimate(0.0, PasswordStrengthLabel.WEAK)
        }
        var poolSize = 0
        if (password.any { it in UPPER }) poolSize += UPPER.length
        if (password.any { it in LOWER }) poolSize += LOWER.length
        if (password.any { it in NUMBERS }) poolSize += NUMBERS.length
        if (password.any { it in SYMBOLS || !it.isLetterOrDigit() }) poolSize += SYMBOLS.length
        if (poolSize == 0) poolSize = 26

        val entropy = password.length * log2(poolSize.toDouble())
        val label = when {
            entropy < 45.0 -> PasswordStrengthLabel.WEAK
            entropy < 65.0 -> PasswordStrengthLabel.FAIR
            entropy < 90.0 -> PasswordStrengthLabel.STRONG
            else -> PasswordStrengthLabel.VERY_STRONG
        }
        return PasswordStrengthEstimate(entropyBits = entropy, label = label)
    }
}
