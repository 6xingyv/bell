// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ios

import com.mocharealm.bell.domain.model.AudioDeliveryPolicy
import com.mocharealm.bell.domain.model.AudioQuality
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.ClientPreferencesRepository

class BellSettingDefinition internal constructor(
    val key: String, val defaultValue: String, val options: List<String>, val accountScoped: Boolean,
)

private data class AppleSetting(val definition: BellSettingDefinition, val validate: (String) -> Boolean)
private val appleLocaleTag = Regex("[A-Za-z]{2,8}([_-][A-Za-z0-9]{1,8}){0,7}")
private val qualities = listOf("low", "medium", "high", "original")

private fun choices(key: String, default: String, values: List<String>, account: Boolean = false) =
    AppleSetting(BellSettingDefinition(key, default, values, account)) { it in values }

private fun toggle(key: String, default: Boolean) = choices(key, default.toString(), listOf("false", "true"))

private fun language(key: String) = AppleSetting(BellSettingDefinition(key, "system", emptyList(), false)) {
    it == "system" || appleLocaleTag.matches(it)
}

private fun pointSize(key: String, default: Int) =
    AppleSetting(BellSettingDefinition(key, default.toString(), emptyList(), false)) {
        it.toIntOrNull()?.let { n -> n in 12..48 } == true
    }

private fun boundedInt(key: String, default: Int, range: IntRange) =
    AppleSetting(BellSettingDefinition(key, default.toString(), emptyList(), false)) {
        it.toIntOrNull()?.let { n -> n in range } == true
    }

private val bellEqualizerPresets = listOf("flat", "classical", "jazz", "pop", "rock")
private fun validEqualizer(value: String): Boolean {
    if (value in bellEqualizerPresets) return true
    if (!value.startsWith("custom:")) return false
    val values = value.removePrefix("custom:").split(',')
    return values.size == 5 && values.all { it.toIntOrNull()?.let { n -> n in -12..12 } == true }
}

private fun weight(key: String, default: String) =
    choices(key, default, listOf("regular", "medium", "semibold", "bold", "heavy"))

private val appleSettings = buildList {
    add(choices("general.theme", "system", listOf("system", "light", "dark")))
    add(choices("general.firstScreen", "library", listOf("library", "home")))
    add(language("general.language"))
    add(language("lyrics.translationLanguage"))
    add(choices("lyrics.phonetics", "automatic", listOf("automatic", "off", "always")))
    add(toggle("lyrics.showPronunciation", true))
    add(toggle("lyrics.showTranslation", true))
    add(toggle("lyrics.karaokeWhenAvailable", true))
    add(toggle("lyrics.blurEffect", true))
    // Match the shared player defaults. These are visual preferences for this device.
    add(toggle("player.dynamicBackground", true))
    add(toggle("player.audioReactiveBackground", false))
    add(toggle("audio.equalizer.enabled", false))
    add(AppleSetting(BellSettingDefinition("audio.equalizer.profile", "flat", bellEqualizerPresets, false),
        ::validEqualizer))
    add(toggle("audio.soundCheck", true))
    // Track/album ReplayGain are native. Do not guess an album identity from display title.
    add(choices("audio.soundCheckMode", "automatic", listOf("automatic", "album", "track")))
    add(toggle("audio.spatialAudio.enabled", false))
    add(boundedInt("audio.spatialAudio.roomStrength", 0, 0..100))
    for (layer in listOf("content", "translation", "pronunciation")) {
        add(pointSize("lyrics.$layer.size", if (layer == "content") 34 else 18))
        add(weight("lyrics.$layer.weight", if (layer == "pronunciation") "semibold" else "bold"))
    }
    add(choices("data.cellularQuality", "high", qualities))
    add(choices("data.wifiQuality", "original", qualities))
    add(choices("data.downloadQuality", "original", qualities))
    add(choices("data.streamingCache", "3 GB", listOf("512 MB", "1 GB", "2 GB", "3 GB", "5 GB")))
    add(choices("data.artworkCache", "1 GB", listOf("256 MB", "512 MB", "1 GB", "2 GB")))
    add(toggle("data.cellularDownloading", true))
    add(toggle("data.downloadPins", false))
    add(toggle("data.optimizeStorage", false))
    val offlineSections = listOf("albums", "artists", "playlists", "songs", "favorites")
    add(AppleSetting(BellSettingDefinition("library.offlineSections", offlineSections.joinToString(","), emptyList(), true)) { value ->
        val parts = value.split(',')
        parts.size == offlineSections.size && parts.map { it.removePrefix("-") }.toSet() == offlineSections.toSet()
    })
    // Local sorts must not leak between accounts on a shared iPhone.
    for (kind in listOf("albums", "artists", "songs", "playlists", "downloads")) {
        val available = listOf("title", "artist", "album", "recentlyAdded") +
            if (kind in setOf("albums", "playlists", "downloads")) listOf("lastPlayed", "updated") else emptyList()
        val sortable = if (kind == "playlists") available + "playlistType" else available
        add(choices("library.$kind.sort", if (kind == "playlists") "playlistType" else "title", sortable, true))
        add(choices("library.$kind.direction", "ascending", listOf("ascending", "descending"), true))
    }
    for (kind in listOf("albums", "playlists", "recentlyAdded"))
        add(choices("library.$kind.layout", "grid", listOf("grid", "list"), true))
}.associateBy { it.definition.key }

internal fun appleSettingDefinitions(): List<BellSettingDefinition> = appleSettings.values.map { it.definition }

internal fun appleSettingKey(key: String, session: Session?): String {
    val definition = appleSettings[key]?.definition ?: throw CoreError("UnsupportedSetting")
    return if (definition.accountScoped) "apple.account." + (session ?: throw CoreError("SignedOut")).diskOwner() + "." + key
        else key
}

internal fun appleSettingValue(prefs: ClientPreferencesRepository, key: String, session: Session?): String? {
    val rule = appleSettings[key] ?: return null
    if (rule.definition.accountScoped && session == null) return null
    return prefs.values.value[appleSettingKey(key, session)]?.takeIf(rule.validate) ?: rule.definition.defaultValue
}

internal fun writeAppleSetting(prefs: ClientPreferencesRepository, key: String, value: String, session: Session?) {
    val rule = appleSettings[key] ?: throw CoreError("UnsupportedSetting")
    require(value.length <= 100 && rule.validate(value))
    prefs.set(appleSettingKey(key, session), value)
}

internal fun appleDeliveryPolicy(prefs: ClientPreferencesRepository) = AudioDeliveryPolicy(
    cellular = AudioQuality.parse(appleSettingValue(prefs, "data.cellularQuality", null), AudioQuality.High),
    wifi = AudioQuality.parse(appleSettingValue(prefs, "data.wifiQuality", null), AudioQuality.Original),
    download = AudioQuality.parse(appleSettingValue(prefs, "data.downloadQuality", null), AudioQuality.Original),
    cellularDownloads = appleSettingValue(prefs, "data.cellularDownloading", null) != "false",
)

internal fun appleArtworkBudget(prefs: ClientPreferencesRepository) =
    appleCacheBudget(appleSettingValue(prefs, "data.artworkCache", null) ?: "1 GB")
internal fun appleStreamingBudget(prefs: ClientPreferencesRepository) =
    appleCacheBudget(appleSettingValue(prefs, "data.streamingCache", null) ?: "3 GB")
private fun appleCacheBudget(option: String): Long {
    val count = option.substringBefore(' ').toLong()
    return if (option.endsWith(" GB")) count * 1024 * 1024 * 1024 else count * 1024 * 1024
}
