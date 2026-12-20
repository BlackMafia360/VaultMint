package com.example.features.vault

import com.example.data.models.VaultCategory
import com.example.data.models.VaultItemSummary

/**
 * Pure helpers for hierarchical Vault folders stored as slash-separated paths
 * inside the existing `folder_name` column (e.g. "GitHub/test1@gmail.com").
 * No database schema migration is required and flat legacy folders keep working.
 */
object VaultFolderPath {

    fun normalize(raw: String): String =
        raw.split('/')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("/")

    fun segments(path: String): List<String> =
        normalize(path).let { clean -> if (clean.isEmpty()) emptyList() else clean.split('/') }

    fun displayName(path: String): String =
        segments(path).lastOrNull().orEmpty()

    fun parentOf(path: String): String? {
        val parts = segments(path)
        return if (parts.size <= 1) null else parts.dropLast(1).joinToString("/")
    }

    fun rootOf(path: String): String =
        segments(path).firstOrNull().orEmpty()

    fun displayBreadcrumb(path: String): String =
        segments(path).joinToString(" › ")

    fun join(parent: String?, child: String): String {
        val cleanChild = normalize(child)
        val cleanParent = parent?.let(::normalize).orEmpty()
        return when {
            cleanParent.isEmpty() -> cleanChild
            cleanChild.isEmpty() -> cleanParent
            else -> "$cleanParent/$cleanChild"
        }
    }

    fun isEqual(a: String, b: String): Boolean =
        normalize(a).equals(normalize(b), ignoreCase = true)

    fun isInsideOrEqual(candidatePath: String, folderPath: String): Boolean {
        val c = normalize(candidatePath).lowercase()
        val f = normalize(folderPath).lowercase()
        if (f.isEmpty()) return true
        return c == f || c.startsWith("$f/")
    }

    fun isDirectMatch(candidatePath: String, folderPath: String): Boolean {
        val c = normalize(candidatePath).lowercase()
        val f = normalize(folderPath).lowercase()
        return c == f
    }

    /**
     * Expands every folder path into all of its ancestor paths so implicit parent
     * folders (e.g. "GitHub" for "GitHub/me@gmail.com") always show up cleanly.
     */
    fun expandWithAncestors(paths: Iterable<String>): List<String> {
        val byKey = LinkedHashMap<String, String>()
        for (raw in paths) {
            val parts = segments(raw)
            var running = ""
            for (part in parts) {
                running = if (running.isEmpty()) part else "$running/$part"
                val key = running.lowercase()
                if (!byKey.containsKey(key)) {
                    byKey[key] = running
                }
            }
        }
        return byKey.values.sortedBy { it.lowercase() }
    }

    /**
     * Returns immediate child folders under [parentFolder] (or top-level folders when null).
     */
    fun immediateChildrenOf(
        parentFolder: String?,
        allFolders: Iterable<String>,
        allItems: Iterable<VaultItemSummary>
    ): List<String> {
        val combined = ArrayList<String>()
        combined.addAll(allFolders)
        for (item in allItems) {
            if (item.folderName.isNotBlank()) combined.add(item.folderName)
        }
        val expanded = expandWithAncestors(combined)
        val normalizedParent = parentFolder?.let(::normalize)?.lowercase()?.takeIf { it.isNotEmpty() }
        return expanded.filter { path ->
            val p = parentOf(path)?.lowercase()
            p == normalizedParent
        }
    }

    /**
     * Returns all folder paths in depth-first pre-order so every subfolder stays
     * directly underneath its parent folder (even when sibling names contain '-' or spaces).
     */
    fun flattenTree(
        allFolders: Iterable<String>,
        allItems: Iterable<VaultItemSummary> = emptyList()
    ): List<String> {
        val combined = ArrayList<String>()
        combined.addAll(allFolders)
        for (item in allItems) {
            if (item.folderName.isNotBlank()) combined.add(item.folderName)
        }
        val expanded = expandWithAncestors(combined)
        val childrenByParent = LinkedHashMap<String?, MutableList<String>>()
        for (path in expanded) {
            val parentKey = parentOf(path)?.lowercase()
            childrenByParent.getOrPut(parentKey) { ArrayList() }.add(path)
        }
        val ordered = ArrayList<String>(expanded.size)
        fun visit(parentKey: String?) {
            val children = childrenByParent[parentKey].orEmpty()
                .sortedBy { displayName(it).lowercase() }
            for (child in children) {
                ordered.add(child)
                visit(child.lowercase())
            }
        }
        visit(null)
        return ordered
    }

    /**
     * Replaces prefix [oldFolder] with [newFolder] on [candidatePath] when matched.
     */
    fun replacePrefix(candidatePath: String, oldFolder: String, newFolder: String): String {
        val cleanCandidate = normalize(candidatePath)
        val cleanOld = normalize(oldFolder)
        val cleanNew = normalize(newFolder)
        if (cleanOld.isEmpty() || cleanNew.isEmpty()) return cleanCandidate
        if (cleanCandidate.equals(cleanOld, ignoreCase = true)) return cleanNew
        if (cleanCandidate.lowercase().startsWith("${cleanOld.lowercase()}/")) {
            val suffix = cleanCandidate.substring(cleanOld.length + 1)
            return "$cleanNew/$suffix"
        }
        return cleanCandidate
    }

    fun countItemsRecursive(folderPath: String, allItems: List<VaultItemSummary>): Int =
        allItems.count { isInsideOrEqual(it.folderName, folderPath) }

    fun countImmediateSubfolders(
        folderPath: String,
        allFolders: List<String>,
        allItems: List<VaultItemSummary>
    ): Int = immediateChildrenOf(folderPath, allFolders, allItems).size

    fun categoryCountsForFolder(
        folderPath: String,
        allItems: List<VaultItemSummary>
    ): Map<VaultCategory, Int> {
        val result = LinkedHashMap<VaultCategory, Int>()
        for (item in allItems) {
            if (isInsideOrEqual(item.folderName, folderPath)) {
                result[item.category] = (result[item.category] ?: 0) + 1
            }
        }
        return result
    }

    /**
     * Suggests a clean account subfolder name from selected items (prefers a shared email address).
     */
    fun suggestSubfolderName(items: Collection<VaultItemSummary>): String? {
        val emails = items.mapNotNull { item ->
            val sub = item.subtitle.trim()
            sub.takeIf { it.contains('@') && !it.contains(' ') && it.length in 5..80 }
        }
        if (emails.isEmpty()) return null
        return emails
            .groupingBy { it.lowercase() }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key
            ?.let { winningLower -> emails.firstOrNull { it.equals(winningLower, ignoreCase = true) } }
    }

    private val genericMatchStopWords = setOf(
        "recovery", "codes", "code", "backup", "unused", "general", "password", "passwords",
        "login", "logins", "2fa", "totp", "auth", "authenticator", "cookie", "cookies",
        "note", "notes", "key", "keys", "account", "accounts", "info", "main", "new",
        "of", "the", "and", "for", "with", "from", "to", "in", "on", "my", "all"
    )

    private fun extractMatchSignals(hints: Collection<String>): Pair<Set<String>, Set<String>> {
        val fullEmails = LinkedHashSet<String>()
        val localEmailParts = LinkedHashSet<String>()
        val wordTokens = LinkedHashSet<String>()

        for (raw in hints) {
            val cleaned = raw.trim().lowercase()
            if (cleaned.isEmpty()) continue
            if (cleaned.contains('@') && !cleaned.contains(' ')) {
                fullEmails.add(cleaned)
                val local = cleaned.substringBefore('@').trim()
                if (local.length >= 4 && local !in genericMatchStopWords) {
                    localEmailParts.add(local)
                }
            } else {
                // Split on common separators while preserving service names like "proton" or "github"
                val parts = cleaned.split(Regex("[\\s/›\\-_.,:;()]+"))
                for (part in parts) {
                    if (part.contains('@')) {
                        fullEmails.add(part)
                        val local = part.substringBefore('@').trim()
                        if (local.length >= 4 && local !in genericMatchStopWords) {
                            localEmailParts.add(local)
                        }
                    } else if (part.length >= 2 && part !in genericMatchStopWords) {
                        wordTokens.add(part)
                    }
                }
            }
        }
        return (fullEmails + localEmailParts) to wordTokens
    }

    private fun scoreTextAgainstSignals(
        titleLower: String,
        subtitleLower: String,
        fullEmails: Set<String>,
        localParts: Set<String>,
        tokens: Set<String>,
        isFolderMatch: Boolean
    ): Int {
        var score = 0
        for (email in fullEmails) {
            if (subtitleLower == email || titleLower == email) {
                score += 120
                break
            } else if (subtitleLower.contains(email) || titleLower.contains(email)) {
                score += 100
                break
            }
        }
        if (score == 0) {
            for (local in localParts) {
                if (subtitleLower.contains(local) || titleLower.contains(local)) {
                    score += 60
                    break
                }
            }
        }
        var bestTokenScore = 0
        for (token in tokens) {
            if (token.length < 3 && titleLower != token) continue
            val candidateScore = when {
                titleLower == token -> if (isFolderMatch) 65 else 70
                titleLower.split(Regex("[\\s/\\-_.,:;()]+")).any { it == token } -> 55
                token.length >= 3 && titleLower.contains(token) -> 45
                token.length >= 3 && subtitleLower.contains(token) -> 20
                else -> 0
            }
            if (candidateScore > bestTokenScore) bestTokenScore = candidateScore
        }
        score += bestTokenScore
        return score
    }

    /**
     * Scores how strongly [item] belongs in [targetFolder] (e.g. "Github/ariyankhan2837@yahoo.com").
     * Higher scores should be ranked first when pulling existing items into a folder.
     */
    fun scoreItemMatchForFolder(item: VaultItemSummary, targetFolder: String): Int {
        val cleanTarget = normalize(targetFolder)
        if (cleanTarget.isEmpty()) return 0

        val segs = segments(cleanTarget)
        val fullEmails = LinkedHashSet<String>()
        val localParts = LinkedHashSet<String>()
        val tokens = LinkedHashSet<String>()
        for (seg in segs) {
            val (emailSignals, wordSignals) = extractMatchSignals(listOf(seg))
            for (sig in emailSignals) {
                if (sig.contains('@')) fullEmails.add(sig) else localParts.add(sig)
            }
            tokens.addAll(wordSignals)
        }

        val titleLower = item.title.trim().lowercase()
        val subtitleLower = item.subtitle.trim().lowercase()
        var score = scoreTextAgainstSignals(
            titleLower = titleLower,
            subtitleLower = subtitleLower,
            fullEmails = fullEmails,
            localParts = localParts,
            tokens = tokens,
            isFolderMatch = true
        )

        val parent = parentOf(cleanTarget)
        val root = rootOf(cleanTarget)
        if (item.folderName.isNotBlank()) {
            if (parent != null && isDirectMatch(item.folderName, parent)) {
                score += 35
            } else if (root.isNotEmpty() && isInsideOrEqual(item.folderName, root) && !isDirectMatch(item.folderName, cleanTarget)) {
                score += 15
            }
        } else if (score > 0) {
            // Boost matching unfiled items slightly ahead of matches already in another folder
            score += 10
        }

        return score
    }

    /**
     * Scores how strongly [candidate] is the matching parent account for an item described by [hints]
     * (title/issuer, account/email, and folder path segments).
     */
    fun scoreParentMatch(candidate: VaultItemSummary, hints: Collection<String>): Int {
        if (hints.isEmpty()) return 0

        val fullEmails = LinkedHashSet<String>()
        val localParts = LinkedHashSet<String>()
        val tokens = LinkedHashSet<String>()
        val folderHints = LinkedHashSet<String>()

        for (raw in hints) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            if (trimmed.contains('/')) {
                folderHints.add(normalize(trimmed))
                val (emailSignals, wordSignals) = extractMatchSignals(segments(trimmed))
                for (sig in emailSignals) {
                    if (sig.contains('@')) fullEmails.add(sig) else localParts.add(sig)
                }
                tokens.addAll(wordSignals)
            } else {
                val (emailSignals, wordSignals) = extractMatchSignals(listOf(trimmed))
                for (sig in emailSignals) {
                    if (sig.contains('@')) fullEmails.add(sig) else localParts.add(sig)
                }
                tokens.addAll(wordSignals)
            }
        }

        val titleLower = candidate.title.trim().lowercase()
        val subtitleLower = candidate.subtitle.trim().lowercase()
        var score = scoreTextAgainstSignals(
            titleLower = titleLower,
            subtitleLower = subtitleLower,
            fullEmails = fullEmails,
            localParts = localParts,
            tokens = tokens,
            isFolderMatch = false
        )

        if (candidate.folderName.isNotBlank()) {
            val candFolder = normalize(candidate.folderName)
            val candRoot = rootOf(candFolder).lowercase()
            val exactFolderMatch = folderHints.any { isEqual(candFolder, it) } ||
                tokens.any { it.length >= 3 && candFolder.lowercase() == it }
            val rootFolderMatch = tokens.any { it.length >= 3 && candRoot == it } ||
                folderHints.any { isInsideOrEqual(candFolder, rootOf(it)) }
            score += when {
                exactFolderMatch -> 45
                rootFolderMatch -> 30
                else -> 0
            }
        }

        return score
    }
}

