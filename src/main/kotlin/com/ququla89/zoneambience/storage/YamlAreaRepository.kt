package com.ququla89.zoneambience.storage

import com.ququla89.zoneambience.model.AmbientSoundPreset
import com.ququla89.zoneambience.model.AreaIdValidator
import com.ququla89.zoneambience.model.AreaShape
import com.ququla89.zoneambience.model.HistoryAction
import com.ququla89.zoneambience.model.HistoryEntry
import com.ququla89.zoneambience.model.ParticleArea
import com.ququla89.zoneambience.model.ParticleEffectConfig
import com.ququla89.zoneambience.model.ParticlePreset
import com.ququla89.zoneambience.model.PseudoWeather
import com.ququla89.zoneambience.model.TimePreset
import org.bukkit.configuration.ConfigurationSection
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.plugin.IllegalPluginAccessException
import org.bukkit.plugin.Plugin
import org.bukkit.scheduler.BukkitTask
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.logging.Level
import java.util.logging.Logger

class YamlAreaRepository(
    private val dataFolder: File,
    private val logger: Logger? = null,
    private val plugin: Plugin? = null,
    private val debounceTicks: Long = DEFAULT_DEBOUNCE_TICKS,
) : AreaRepository {
    private data class Versioned<T>(val generation: Long, val value: T)

    private data class HistorySnapshot(val entries: List<HistoryEntry>, val nextHistoryId: Long)

    private data class FlushBatch(
        val areas: Versioned<List<ParticleArea>>?,
        val history: Versioned<HistorySnapshot>?,
        val preferences: Versioned<Set<UUID>>?,
    ) {
        val isEmpty: Boolean
            get() = areas == null && history == null && preferences == null
    }

    private val stateLock = Any()
    private val ioLock = Any()

    private var areasGeneration = 0L
    private var historyGeneration = 0L
    private var preferencesGeneration = 0L

    private var lastWrittenAreasGen = 0L
    private var lastWrittenHistoryGen = 0L
    private var lastWrittenPreferencesGen = 0L

    private var pendingAreas: Versioned<List<ParticleArea>>? = null
    private var pendingHistory: Versioned<HistorySnapshot>? = null
    private var pendingPreferences: Versioned<Set<UUID>>? = null
    private var debounceTask: BukkitTask? = null

    private val areasFile: File
        get() = File(dataFolder, "areas.yml")

    private val historyFile: File
        get() = File(dataFolder, "history.yml")

    private val preferencesFile: File
        get() = File(dataFolder, "preferences.yml")

    override fun load(): PersistedState {
        if (!dataFolder.exists()) {
            dataFolder.mkdirs()
        }
        val areas = loadAreas()
        val (history, nextId) = loadHistory()
        val disabled = loadDisabledPlayers()
        return PersistedState(areas, history, disabled, nextId)
    }

    override fun saveAreas(areas: List<ParticleArea>) {
        val snapshot = areas.toList()
        val syncBatch =
            synchronized(stateLock) {
                val versioned = Versioned(++areasGeneration, snapshot)
                if (canScheduleAsync()) {
                    pendingAreas = versioned
                    scheduleDebounceLocked()
                } else {
                    pendingAreas = null
                    FlushBatch(areas = versioned, history = null, preferences = null)
                }
            }
        if (syncBatch != null) {
            writeBatch(syncBatch)
        }
    }

    override fun saveHistory(history: List<HistoryEntry>, nextHistoryId: Long) {
        val snapshot = HistorySnapshot(history.toList(), nextHistoryId)
        val syncBatch =
            synchronized(stateLock) {
                val versioned = Versioned(++historyGeneration, snapshot)
                if (canScheduleAsync()) {
                    pendingHistory = versioned
                    scheduleDebounceLocked()
                } else {
                    pendingHistory = null
                    FlushBatch(areas = null, history = versioned, preferences = null)
                }
            }
        if (syncBatch != null) {
            writeBatch(syncBatch)
        }
    }

    override fun savePreferences(disabledPlayers: Set<UUID>) {
        val snapshot = disabledPlayers.toSet()
        val syncBatch =
            synchronized(stateLock) {
                val versioned = Versioned(++preferencesGeneration, snapshot)
                if (canScheduleAsync()) {
                    pendingPreferences = versioned
                    scheduleDebounceLocked()
                } else {
                    pendingPreferences = null
                    FlushBatch(areas = null, history = null, preferences = versioned)
                }
            }
        if (syncBatch != null) {
            writeBatch(syncBatch)
        }
    }

    override fun flushSync() {
        val batch =
            synchronized(stateLock) {
                debounceTask?.cancel()
                debounceTask = null
                takePendingLocked()
            }
        writeBatch(batch)
    }

    private fun canScheduleAsync(): Boolean {
        val targetPlugin = plugin ?: return false
        return targetPlugin.isEnabled
    }

    private fun scheduleDebounceLocked(): FlushBatch? {
        if (debounceTask != null) return null
        val targetPlugin = plugin ?: return takePendingLocked()
        return try {
            debounceTask =
                targetPlugin.server.scheduler.runTaskLater(
                    targetPlugin,
                    Runnable { dispatchAsyncFlush() },
                    debounceTicks.coerceAtLeast(1L),
                )
            null
        } catch (_: IllegalPluginAccessException) {
            takePendingLocked()
        }
    }

    private fun dispatchAsyncFlush() {
        val batch =
            synchronized(stateLock) {
                debounceTask = null
                takePendingLocked()
            }
        if (batch.isEmpty) return

        val targetPlugin = plugin
        if (targetPlugin == null || !targetPlugin.isEnabled) {
            writeBatch(batch)
            return
        }
        try {
            targetPlugin.server.scheduler.runTaskAsynchronously(
                targetPlugin,
                Runnable { writeBatch(batch) },
            )
        } catch (_: IllegalPluginAccessException) {
            writeBatch(batch)
        }
    }

    private fun takePendingLocked(): FlushBatch {
        val batch = FlushBatch(pendingAreas, pendingHistory, pendingPreferences)
        pendingAreas = null
        pendingHistory = null
        pendingPreferences = null
        return batch
    }

    private fun writeBatch(batch: FlushBatch) {
        if (batch.isEmpty) return
        synchronized(ioLock) {
            batch.areas?.let { versioned ->
                if (versioned.generation > lastWrittenAreasGen) {
                    writeAreasSync(versioned.value)
                    lastWrittenAreasGen = versioned.generation
                }
            }
            batch.history?.let { versioned ->
                if (versioned.generation > lastWrittenHistoryGen) {
                    writeHistorySync(versioned.value.entries, versioned.value.nextHistoryId)
                    lastWrittenHistoryGen = versioned.generation
                }
            }
            batch.preferences?.let { versioned ->
                if (versioned.generation > lastWrittenPreferencesGen) {
                    writePreferencesSync(versioned.value)
                    lastWrittenPreferencesGen = versioned.generation
                }
            }
        }
    }

    private fun writeAreasSync(areas: List<ParticleArea>) {
        val yaml = YamlConfiguration()
        for (area in areas) {
            if (!AreaIdValidator.isValid(area.id)) continue
            val section = yaml.createSection("areas.${area.id}")
            writeArea(section, area)
        }
        atomicWrite(areasFile, yaml.saveToString())
    }

    private fun writeHistorySync(history: List<HistoryEntry>, nextHistoryId: Long) {
        val yaml = YamlConfiguration()
        yaml.set("next-id", nextHistoryId)
        for (entry in history) {
            val section = yaml.createSection("entries.${entry.id}")
            section.set("timestamp", entry.timestamp)
            section.set("actor-uuid", entry.actorUuid.toString())
            section.set("actor-name", entry.actorName)
            section.set("action", entry.action.name)
            section.set("area-id", entry.areaId)
            section.set("area-name", entry.areaName)
            if (entry.before != null) {
                writeArea(section.createSection("before"), entry.before)
            }
            if (entry.after != null) {
                writeArea(section.createSection("after"), entry.after)
            }
        }
        atomicWrite(historyFile, yaml.saveToString())
    }

    private fun writePreferencesSync(disabledPlayers: Set<UUID>) {
        val yaml = YamlConfiguration()
        yaml.set("disabled-players", disabledPlayers.map { it.toString() }.sorted())
        atomicWrite(preferencesFile, yaml.saveToString())
    }

    companion object {
        const val DEFAULT_DEBOUNCE_TICKS: Long = 20L
    }

    private fun loadAreas(): List<ParticleArea> {
        if (!areasFile.exists()) return emptyList()
        val yaml = YamlConfiguration.loadConfiguration(areasFile)
        val root = yaml.getConfigurationSection("areas") ?: return emptyList()
        val list = mutableListOf<ParticleArea>()
        for (key in root.getKeys(false)) {
            if (!AreaIdValidator.isValid(key)) {
                logger?.warning("不正なエリアキーをスキップしました: $key")
                continue
            }
            val section = root.getConfigurationSection(key) ?: continue
            val parsed = readArea(key, section)
            if (parsed != null) {
                list.add(parsed)
            }
        }
        return list
    }

    private fun loadHistory(): Pair<List<HistoryEntry>, Long> {
        if (!historyFile.exists()) return emptyList<HistoryEntry>() to 1L
        val yaml = YamlConfiguration.loadConfiguration(historyFile)
        var maxId = 0L
        val root = yaml.getConfigurationSection("entries")
        val list = mutableListOf<HistoryEntry>()
        if (root != null) {
            for (key in root.getKeys(false)) {
                val id = key.toLongOrNull() ?: continue
                if (id > maxId) maxId = id
                val section = root.getConfigurationSection(key) ?: continue
                val actorUuid =
                    runCatching { UUID.fromString(section.getString("actor-uuid")) }.getOrNull() ?: continue
                val areaId = AreaIdValidator.sanitizeOrNull(section.getString("area-id")) ?: continue
                val before = section.getConfigurationSection("before")?.let { readArea(areaId, it) }
                val after = section.getConfigurationSection("after")?.let { readArea(areaId, it) }
                list.add(
                    HistoryEntry(
                        id = id,
                        timestamp = section.getLong("timestamp"),
                        actorUuid = actorUuid,
                        actorName = section.getString("actor-name") ?: "Unknown",
                        action = HistoryAction.fromKey(section.getString("action")),
                        areaId = areaId,
                        areaName = section.getString("area-name") ?: areaId,
                        before = before,
                        after = after,
                    ),
                )
            }
        }
        list.sortBy { it.id }
        val nextId = maxOf(yaml.getLong("next-id", 1L), maxId + 1L)
        return list to nextId
    }

    private fun loadDisabledPlayers(): Set<UUID> {
        if (!preferencesFile.exists()) return emptySet()
        val yaml = YamlConfiguration.loadConfiguration(preferencesFile)
        return yaml
            .getStringList("disabled-players")
            .mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }
            .toSet()
    }

    private fun writeArea(section: ConfigurationSection, area: ParticleArea) {
        section.set("id", area.id)
        section.set("name", area.name)
        section.set("world", area.worldName)
        section.set("owner-uuid", area.ownerUuid.toString())
        section.set("owner-name", area.ownerName)
        section.set("created-from-item", area.createdFromItem)
        section.set("created-at", area.createdAt)
        section.set("updated-at", area.updatedAt)

        val shapeSection = section.createSection("shape")
        when (val shape = area.shape) {
            is AreaShape.Box -> {
                shapeSection.set("type", "BOX")
                shapeSection.set("min-x", shape.minX)
                shapeSection.set("min-y", shape.minY)
                shapeSection.set("min-z", shape.minZ)
                shapeSection.set("max-x", shape.maxX)
                shapeSection.set("max-y", shape.maxY)
                shapeSection.set("max-z", shape.maxZ)
            }

            is AreaShape.Cylinder -> {
                shapeSection.set("type", "CYLINDER")
                shapeSection.set("center-x", shape.centerX)
                shapeSection.set("center-z", shape.centerZ)
                shapeSection.set("min-y", shape.minY)
                shapeSection.set("max-y", shape.maxY)
                shapeSection.set("radius", shape.radius)
            }
        }

        val effectSection = section.createSection("effect")
        effectSection.set("particle", area.effect.particle.name)
        effectSection.set("weather", area.effect.weather.name)
        effectSection.set("time", area.effect.time.name)
        effectSection.set("sound", area.effect.sound.name)
        effectSection.set("density", area.effect.density)
        effectSection.set("item-material", area.effect.itemMaterialKey)
        if (area.effect.itemDisplayName != null) {
            effectSection.set("item-display-name", area.effect.itemDisplayName)
        }
    }

    private fun readArea(fallbackId: String, section: ConfigurationSection): ParticleArea? {
        val id = AreaIdValidator.sanitizeOrNull(section.getString("id") ?: fallbackId) ?: return null
        val worldName = section.getString("world")?.takeIf { it.isNotBlank() } ?: return null
        val ownerUuid =
            runCatching { UUID.fromString(section.getString("owner-uuid")) }.getOrNull() ?: return null
        val shapeSection = section.getConfigurationSection("shape") ?: return null
        val shape =
            when (shapeSection.getString("type")?.uppercase()) {
                "CYLINDER" ->
                    AreaShape.Cylinder.of(
                        centerX = shapeSection.getDouble("center-x"),
                        centerZ = shapeSection.getDouble("center-z"),
                        y1 = shapeSection.getInt("min-y"),
                        y2 = shapeSection.getInt("max-y"),
                        radius = shapeSection.getDouble("radius", 5.0),
                    )

                else ->
                    AreaShape.Box.of(
                        x1 = shapeSection.getInt("min-x"),
                        y1 = shapeSection.getInt("min-y"),
                        z1 = shapeSection.getInt("min-z"),
                        x2 = shapeSection.getInt("max-x"),
                        y2 = shapeSection.getInt("max-y"),
                        z2 = shapeSection.getInt("max-z"),
                    )
            }
        val effectSection = section.getConfigurationSection("effect")
        val effect =
            ParticleEffectConfig(
                particle = ParticlePreset.fromKey(effectSection?.getString("particle")),
                weather = PseudoWeather.fromKey(effectSection?.getString("weather")),
                time = TimePreset.fromKey(effectSection?.getString("time")),
                sound = AmbientSoundPreset.fromKey(effectSection?.getString("sound")),
                density = effectSection?.getInt("density", 2) ?: 2,
                itemMaterialKey = effectSection?.getString("item-material") ?: "PINK_DYE",
                itemDisplayName = effectSection?.getString("item-display-name"),
            ).normalized()

        return ParticleArea(
            id = id,
            name = section.getString("name") ?: id,
            worldName = worldName,
            ownerUuid = ownerUuid,
            ownerName = section.getString("owner-name") ?: "Unknown",
            shape = shape,
            effect = effect,
            createdFromItem = section.getBoolean("created-from-item", false),
            createdAt = section.getLong("created-at", System.currentTimeMillis()),
            updatedAt = section.getLong("updated-at", System.currentTimeMillis()),
        )
    }

    private fun atomicWrite(target: File, content: String) {
        try {
            dataFolder.mkdirs()
            val temp = File(dataFolder, "${target.name}.tmp")
            temp.writeText(content, Charsets.UTF_8)
            try {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: Exception) {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: Exception) {
            logger?.log(Level.SEVERE, "ファイルの保存に失敗しました: ${target.name}", e)
        }
    }
}
