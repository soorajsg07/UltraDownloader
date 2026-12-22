package com.soorajsg.ultradownloader

import android.content.Context
import io.github.edsuns.adfilter.AdFilter
import io.github.edsuns.adfilter.DownloadState
import io.github.edsuns.adfilter.Filter

data class BrowserFilterDefinition(
    val name: String,
    val url: String,
    val description: String
)

data class BrowserFilterStatus(
    val id: String,
    val url: String,
    val name: String,
    val description: String,
    val enabled: Boolean,
    val downloaded: Boolean,
    val state: String,
    val rulesCount: Int,
    val updatedAt: Long
)

object BrowserAdBlockManager {
    private const val PREFS = "ultra_browser_adblock"
    private const val KEY_INITIALIZED = "initialized"
    private const val KEY_ALLOWED_DOMAINS = "allowed_domains"
    private const val KEY_ENABLED_FILTER_URLS = "enabled_filter_urls"

    val filterDefinitions = listOf(
        BrowserFilterDefinition(
            name = "EasyList",
            url = "https://easylist.to/easylist/easylist.txt",
            description = "General advertisements, banners and many video ad resources."
        ),
        BrowserFilterDefinition(
            name = "EasyPrivacy",
            url = "https://easylist.to/easylist/easyprivacy.txt",
            description = "Tracking scripts, analytics, beacons and tracking pixels."
        ),
        BrowserFilterDefinition(
            name = "IndianList",
            url = "https://easylist-downloads.adblockplus.org/indianlist.txt",
            description = "Supplementary rules for Indian-language websites."
        )
    )

    fun initialize(context: Context) {
        val appContext = context.applicationContext
        val filter = AdFilter.create(appContext)
        val preferences = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        if (!preferences.getBoolean(KEY_INITIALIZED, false)) {
            // Start opt-in. The first app launch must not silently enable filtering.
            filter.viewModel.isEnabled.value = false
            preferences.edit().putBoolean(KEY_INITIALIZED, true).apply()
        }

        ensureSubscriptions(filter)
        applyAllowedDomains(filter, preferences)
    }

    private fun getFilter(context: Context): AdFilter {
        return AdFilter.get(context.applicationContext)
    }

    private fun ensureSubscriptions(filter: AdFilter): List<Filter> {
        val viewModel = filter.viewModel
        val current = viewModel.filters.value?.values?.toList().orEmpty()
        val result = mutableListOf<Filter>()

        filterDefinitions.forEach { definition ->
            val existing = current.firstOrNull { it.url == definition.url }
            val item = existing ?: viewModel.addFilter(definition.name, definition.url)
            result += item
        }
        return result
    }

    fun isEnabled(context: Context): Boolean {
        return runCatching { getFilter(context).viewModel.isEnabled.value == true }
            .getOrDefault(false)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        val appContext = context.applicationContext
        val preferences = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val filter = getFilter(appContext)
        val items = ensureSubscriptions(filter)
        val viewModel = filter.viewModel

        // On first enable, turn on the three bundled lists. Later toggles
        // preserve the user's per-list choices.
        val savedSelection = preferences.getStringSet(KEY_ENABLED_FILTER_URLS, null)
        val enabledUrls = savedSelection?.toMutableSet()
            ?: filterDefinitions.map { it.url }.toMutableSet().also {
                preferences.edit().putStringSet(KEY_ENABLED_FILTER_URLS, it).apply()
            }

        viewModel.isEnabled.value = enabled

        if (enabled) {
            applyAllowedDomains(filter, preferences)
            items.forEach { item ->
                if (item.url !in enabledUrls) {
                    viewModel.setFilterEnabled(item.id, false)
                } else {
                    when {
                        item.hasDownloaded() -> viewModel.setFilterEnabled(item.id, true)
                        !item.downloadState.isRunning -> viewModel.download(item.id)
                    }
                }
            }
        }
    }

    fun setFilterEnabled(context: Context, url: String, enabled: Boolean) {
        val filter = getFilter(context)
        val item = ensureSubscriptions(filter).firstOrNull { it.url == url } ?: return
        val viewModel = filter.viewModel
        val preferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val enabledUrls = preferences.getStringSet(KEY_ENABLED_FILTER_URLS, null)
            ?.toMutableSet()
            ?: filterDefinitions.map { it.url }.toMutableSet()

        if (enabled) enabledUrls.add(url) else enabledUrls.remove(url)
        preferences.edit().putStringSet(KEY_ENABLED_FILTER_URLS, enabledUrls).apply()

        // Master switch stays authoritative: saving a list choice never
        // silently turns the whole blocker on.
        if (viewModel.isEnabled.value != true) return

        if (!enabled) {
            viewModel.setFilterEnabled(item.id, false)
            return
        }

        val refreshed = viewModel.filters.value?.get(item.id) ?: item
        if (refreshed.hasDownloaded()) {
            viewModel.setFilterEnabled(refreshed.id, true)
        } else if (!refreshed.downloadState.isRunning) {
            viewModel.download(refreshed.id)
        }
    }

    fun updateFilters(context: Context) {
        val filter = getFilter(context)
        val viewModel = filter.viewModel
        ensureSubscriptions(filter).forEach { item ->
            if (item.isEnabled && !item.downloadState.isRunning) {
                viewModel.download(item.id)
            }
        }
    }

    fun filterStatuses(context: Context): List<BrowserFilterStatus> {
        val filter = getFilter(context)
        val items = ensureSubscriptions(filter)
        return filterDefinitions.mapNotNull { definition ->
            val item = items.firstOrNull { it.url == definition.url } ?: return@mapNotNull null
            BrowserFilterStatus(
                id = item.id,
                url = item.url,
                name = definition.name,
                description = definition.description,
                enabled = item.isEnabled,
                downloaded = item.hasDownloaded(),
                state = item.downloadState.name,
                rulesCount = item.filtersCount,
                updatedAt = item.updateTime
            )
        }
    }

    fun allowedDomains(context: Context): List<String> {
        return context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_ALLOWED_DOMAINS, emptySet())
            .orEmpty()
            .toList()
            .sorted()
    }

    fun addAllowedDomain(context: Context, rawDomain: String): Boolean {
        val domain = normalizeDomain(rawDomain) ?: return false
        val appContext = context.applicationContext
        val preferences = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val domains = preferences.getStringSet(KEY_ALLOWED_DOMAINS, emptySet())
            .orEmpty().toMutableSet()

        if (!domains.add(domain)) return true
        preferences.edit().putStringSet(KEY_ALLOWED_DOMAINS, domains).apply()
        applyAllowedDomains(getFilter(appContext), preferences)
        return true
    }

    fun removeAllowedDomain(context: Context, domain: String) {
        val appContext = context.applicationContext
        val preferences = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val domains = preferences.getStringSet(KEY_ALLOWED_DOMAINS, emptySet())
            .orEmpty().toMutableSet()
        if (domains.remove(domain)) {
            preferences.edit().putStringSet(KEY_ALLOWED_DOMAINS, domains).apply()
            applyAllowedDomains(getFilter(appContext), preferences)
        }
    }

    private fun normalizeDomain(raw: String): String? {
        val candidate = raw.trim()
            .lowercase()
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .removePrefix("www.")
            .trimEnd('.')

        if (candidate.isBlank() || candidate.length > 253 || candidate.contains("..")) return null
        val labels = candidate.split('.')
        if (labels.size < 2) return null

        val validLabel = Regex("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$")
        if (labels.any { !validLabel.matches(it) }) return null
        return candidate
    }

    private fun applyAllowedDomains(
        filter: AdFilter,
        preferences: android.content.SharedPreferences
    ) {
        val custom = filter.customFilter
        val domains = preferences.getStringSet(KEY_ALLOWED_DOMAINS, emptySet()).orEmpty()

        // Keep a comment in the custom list so an empty allowlist is still
        // written to the filter engine after the final domain is removed.
        val marker = "! UltraDownloader managed browser allowlist"
        if (!custom.contains(marker)) custom.append(marker)

        // Rebuild only this app's domain-wide exception rules so removing a
        // domain from the allowlist really takes effect.
        val oldAllowRules = (0 until custom.size())
            .map { custom.get(it) }
            .filter { it.startsWith("@@||") && it.endsWith("^$document") }
        oldAllowRules.forEach { custom.remove(it) }

        domains.forEach { domain ->
            val rule = "@@||$domain^$document"
            if (!custom.contains(rule)) custom.append(rule)
        }
        custom.flush()

        if (filter.viewModel.isEnabled.value == true && domains.isNotEmpty()) {
            filter.viewModel.enableCustomFilter()
        } else {
            filter.viewModel.disableCustomFilter()
        }
    }

    private const val document = "document"
}
