package com.ququla89.zoneambience.integration

import com.ququla89.zoneambience.model.AreaShape
import com.sk89q.worldedit.bukkit.BukkitAdapter
import com.sk89q.worldedit.math.BlockVector3
import com.sk89q.worldguard.LocalPlayer
import com.sk89q.worldguard.WorldGuard
import com.sk89q.worldguard.bukkit.WorldGuardPlugin
import com.sk89q.worldguard.protection.ApplicableRegionSet
import com.sk89q.worldguard.protection.RegionResultSet
import com.sk89q.worldguard.protection.flags.Flags
import com.sk89q.worldguard.protection.flags.StateFlag
import com.sk89q.worldguard.protection.flags.registry.FlagConflictException
import com.sk89q.worldguard.protection.regions.ProtectedCuboidRegion
import com.sk89q.worldguard.protection.regions.ProtectedRegion
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.plugin.java.JavaPlugin
import java.util.logging.Level
import kotlin.math.floor

sealed interface ProtectionResult {
    data object Allowed : ProtectionResult

    data class Denied(val reason: String) : ProtectionResult
}

class WorldGuardHook(private val plugin: JavaPlugin) {
    private var areaFlag: StateFlag? = null
    private var warned = false

    fun registerFlag() {
        if (plugin.server.pluginManager.getPlugin("WorldGuard") == null) return
        try {
            areaFlag = WorldGuardDelegate.registerFlag(plugin)
        } catch (t: Throwable) {
            plugin.logger.log(Level.WARNING, "WorldGuard フラグの登録に失敗しました: ${t.message}", t)
        }
    }

    fun canModifyArea(player: Player, world: World, shape: AreaShape): ProtectionResult {
        if (player.hasPermission("zoneambience.admin")) {
            return ProtectionResult.Allowed
        }
        val wgPlugin = plugin.server.pluginManager.getPlugin("WorldGuard")
        if (wgPlugin == null || !wgPlugin.isEnabled) {
            return ProtectionResult.Allowed
        }
        return try {
            WorldGuardDelegate.canModifyArea(player, world, shape, areaFlag)
        } catch (t: Throwable) {
            if (!warned) {
                plugin.logger.log(Level.WARNING, "WorldGuard 保護判定に失敗したため安全側で拒否しました", t)
                warned = true
            }
            ProtectionResult.Denied("保護プラグインの権限確認に失敗したため操作を中止しました。")
        }
    }

    fun isDisplayAllowed(player: Player, location: Location): Boolean {
        val flag = areaFlag ?: return true
        val wgPlugin = plugin.server.pluginManager.getPlugin("WorldGuard")
        if (wgPlugin == null || !wgPlugin.isEnabled) return true
        return try {
            WorldGuardDelegate.isDisplayAllowed(player, location, flag)
        } catch (_: Throwable) {
            true
        }
    }
}

internal object WorldGuardDelegate {
    private const val FLAG_NAME = "zone-ambience"
    private const val TEMP_REGION_ID = "__zoneambience_check__"

    fun registerFlag(owner: JavaPlugin): StateFlag? {
        val registry = WorldGuard.getInstance().flagRegistry
        val candidate = StateFlag(FLAG_NAME, true)
        return try {
            registry.register(candidate)
            candidate
        } catch (_: FlagConflictException) {
            (registry.get(FLAG_NAME) as? StateFlag).also {
                if (it == null) {
                    owner.logger.severe("WorldGuard フラグ $FLAG_NAME が互換性のない型で登録されています。")
                }
            }
        } catch (e: IllegalStateException) {
            owner.logger.warning("WorldGuard フラグ登録にはサーバー再起動が必要です: ${e.message}")
            null
        }
    }

    fun canModifyArea(player: Player, world: World, shape: AreaShape, flag: StateFlag?): ProtectionResult {
        val wg = WorldGuard.getInstance()
        val localPlayer = WorldGuardPlugin.inst().wrapPlayer(player)
        val adaptedWorld = BukkitAdapter.adapt(world)
        if (wg.platform.sessionManager.hasBypass(localPlayer, adaptedWorld)) {
            return ProtectionResult.Allowed
        }

        val regionManager = wg.platform.regionContainer.get(adaptedWorld) ?: return ProtectionResult.Allowed
        val (minVec, maxVec) = toBoundingBox(shape)
        val candidate = ProtectedCuboidRegion(TEMP_REGION_ID, true, minVec, maxVec)
        val applicable = regionManager.getApplicableRegions(candidate)
        val globalRegion = regionManager.getRegion(ProtectedRegion.GLOBAL_REGION)
        return evaluateApplicableRegions(candidate, applicable, globalRegion, localPlayer, flag)
    }

    internal fun toBoundingBox(shape: AreaShape): Pair<BlockVector3, BlockVector3> = when (shape) {
        is AreaShape.Box ->
            BlockVector3.at(shape.minX, shape.minY, shape.minZ) to
                BlockVector3.at(shape.maxX, shape.maxY, shape.maxZ)

        is AreaShape.Cylinder -> {
            val minX = floor(shape.centerX - shape.radius).toInt()
            val maxX = floor(shape.centerX + shape.radius).toInt()
            val minZ = floor(shape.centerZ - shape.radius).toInt()
            val maxZ = floor(shape.centerZ + shape.radius).toInt()
            BlockVector3.at(minX, shape.minY, minZ) to
                BlockVector3.at(maxX, shape.maxY, maxZ)
        }
    }

    internal fun evaluateApplicableRegions(
        candidate: ProtectedCuboidRegion,
        applicable: ApplicableRegionSet,
        globalRegion: ProtectedRegion?,
        localPlayer: LocalPlayer,
        flag: StateFlag?,
    ): ProtectionResult {
        if (!applicable.testState(localPlayer, Flags.BUILD)) {
            return ProtectionResult.Denied("選択範囲内に建築権限のない保護領域が含まれています。")
        }
        if (flag != null && applicable.queryState(localPlayer, flag) == StateFlag.State.DENY) {
            return ProtectionResult.Denied("選択範囲内の保護領域で zone-ambience フラグが禁止されています。")
        }

        val regions = applicable.regions
        for (region in regions) {
            val single = RegionResultSet(setOf(region), globalRegion)
            val buildDenied = !single.testState(localPlayer, Flags.BUILD)
            val flagDenied = flag != null && single.queryState(localPlayer, flag) == StateFlag.State.DENY
            if (!buildDenied && !flagDenied) continue

            val coveredByHigherAllowed =
                regions.any { other ->
                    other !== region &&
                        other.priority > region.priority &&
                        containsAllCorners(other, candidate) &&
                        isAllowedInSingleRegion(other, globalRegion, localPlayer, flag)
                }
            if (!coveredByHigherAllowed) {
                return if (buildDenied) {
                    ProtectionResult.Denied("選択範囲内に建築権限のない保護領域 (${region.id}) が含まれています。")
                } else {
                    ProtectionResult.Denied("選択範囲内の保護領域 (${region.id}) で zone-ambience フラグが禁止されています。")
                }
            }
        }
        return ProtectionResult.Allowed
    }

    private fun isAllowedInSingleRegion(
        region: ProtectedRegion,
        globalRegion: ProtectedRegion?,
        localPlayer: LocalPlayer,
        flag: StateFlag?,
    ): Boolean {
        val single = RegionResultSet(setOf(region), globalRegion)
        if (!single.testState(localPlayer, Flags.BUILD)) return false
        if (flag != null && single.queryState(localPlayer, flag) == StateFlag.State.DENY) return false
        return true
    }

    private fun containsAllCorners(container: ProtectedRegion, candidate: ProtectedCuboidRegion): Boolean {
        val min = candidate.minimumPoint
        val max = candidate.maximumPoint
        val xs = intArrayOf(min.x(), max.x())
        val ys = intArrayOf(min.y(), max.y())
        val zs = intArrayOf(min.z(), max.z())
        for (x in xs) {
            for (y in ys) {
                for (z in zs) {
                    if (!container.contains(BlockVector3.at(x, y, z))) {
                        return false
                    }
                }
            }
        }
        return true
    }

    fun isDisplayAllowed(player: Player, location: Location, flag: StateFlag): Boolean {
        val query =
            WorldGuard
                .getInstance()
                .platform.regionContainer
                .createQuery()
        val localPlayer = WorldGuardPlugin.inst().wrapPlayer(player)
        val state = query.queryState(BukkitAdapter.adapt(location), localPlayer, flag)
        return state != StateFlag.State.DENY
    }
}
