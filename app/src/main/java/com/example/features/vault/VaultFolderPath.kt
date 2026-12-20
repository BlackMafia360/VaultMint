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
}
