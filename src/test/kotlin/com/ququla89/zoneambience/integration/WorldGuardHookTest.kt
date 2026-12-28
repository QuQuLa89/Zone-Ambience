package com.ququla89.zoneambience.integration

import com.ququla89.zoneambience.model.AreaShape
import com.sk89q.worldedit.math.BlockVector3
import com.sk89q.worldguard.LocalPlayer
import com.sk89q.worldguard.domains.Association
import com.sk89q.worldguard.protection.RegionResultSet
import com.sk89q.worldguard.protection.flags.Flags
import com.sk89q.worldguard.protection.flags.StateFlag
import com.sk89q.worldguard.protection.regions.ProtectedCuboidRegion
import com.sk89q.worldguard.protection.regions.ProtectedRegion
import org.bukkit.Server
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.plugin.PluginManager
import org.bukkit.plugin.java.JavaPlugin
import org.mockito.Mockito
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class WorldGuardHookTest {
    private fun mockLocalPlayer(uuid: UUID = UUID.randomUUID()): LocalPlayer {
        val player = Mockito.mock(LocalPlayer::class.java)
        Mockito.`when`(player.uniqueId).thenReturn(uuid)
        Mockito.`when`(player.name).thenReturn("Tester")
        Mockito.`when`(player.groups).thenReturn(emptyArray())
        Mockito.`when`(player.getAssociation(Mockito.anyList())).thenAnswer { invocation ->
            val regions = invocation.getArgument<List<ProtectedRegion>>(0)
            when {
                regions.any { it.owners.contains(player) } -> Association.OWNER
                regions.any { it.members.contains(player) } -> Association.MEMBER
                else -> Association.NON_MEMBER
            }
        }
        return player
    }

    @Test
    fun `toBoundingBox computes exact bounds for box and cylinder`() {
        val box = AreaShape.Box.of(10, 64, -5, 20, 80, 5)
        val (boxMin, boxMax) = WorldGuardDelegate.toBoundingBox(box)
        assertEquals(BlockVector3.at(10, 64, -5), boxMin)
        assertEquals(BlockVector3.at(20, 80, 5), boxMax)

        val cylinder = AreaShape.Cylinder.of(10.5, 20.5, 60, 72, 3.0)
        val (cylMin, cylMax) = WorldGuardDelegate.toBoundingBox(cylinder)
        assertEquals(BlockVector3.at(7, 60, 17), cylMin)
        assertEquals(BlockVector3.at(13, 72, 23), cylMax)
    }

    @Test
    fun `denies when small protected region inside candidate lacks build permission`() {
        val localPlayer = mockLocalPlayer()
        val candidate =
            ProtectedCuboidRegion(
                "__zoneambience_check__",
                true,
                BlockVector3.at(0, 64, 0),
                BlockVector3.at(20, 80, 20),
            )
        // 3x3 region sitting in the gap between step=8 grid points (e.g., x=3..5, z=3..5)
        val smallProtected = ProtectedCuboidRegion("small_spawn", BlockVector3.at(3, 64, 3), BlockVector3.at(5, 70, 5))
        smallProtected.setFlag(Flags.BUILD, StateFlag.State.DENY)

        val applicable = RegionResultSet(setOf(smallProtected), null)
        val result = WorldGuardDelegate.evaluateApplicableRegions(candidate, applicable, null, localPlayer, null)

        assertIs<ProtectionResult.Denied>(result)
    }

    @Test
    fun `denies when custom zone-ambience flag is DENY`() {
        val ownerUuid = UUID.randomUUID()
        val localPlayer = mockLocalPlayer(ownerUuid)
        val flag = StateFlag("zone-ambience", true)

        val candidate =
            ProtectedCuboidRegion(
                "__zoneambience_check__",
                true,
                BlockVector3.at(0, 64, 0),
                BlockVector3.at(10, 70, 10),
            )
        val region = ProtectedCuboidRegion("no_ambience", BlockVector3.at(2, 64, 2), BlockVector3.at(4, 70, 4))
        region.owners.addPlayer(ownerUuid)
        region.setFlag(Flags.BUILD, StateFlag.State.ALLOW)
        region.setFlag(flag, StateFlag.State.DENY)

        val applicable = RegionResultSet(setOf(region), null)
        val result = WorldGuardDelegate.evaluateApplicableRegions(candidate, applicable, null, localPlayer, flag)

        assertIs<ProtectionResult.Denied>(result)
    }

    @Test
    fun `denies when disjoint lower-priority unowned region also intersects candidate`() {
        val playerUuid = UUID.randomUUID()
        val localPlayer = mockLocalPlayer(playerUuid)
        val candidate =
            ProtectedCuboidRegion(
                "__zoneambience_check__",
                true,
                BlockVector3.at(0, 64, 0),
                BlockVector3.at(20, 70, 20),
            )

        val ownPlot = ProtectedCuboidRegion("own_plot", BlockVector3.at(0, 64, 0), BlockVector3.at(8, 70, 8))
        ownPlot.priority = 10
        ownPlot.owners.addPlayer(playerUuid)
        ownPlot.setFlag(Flags.BUILD, StateFlag.State.ALLOW)

        val neighborPlot =
            ProtectedCuboidRegion("neighbor_plot", BlockVector3.at(12, 64, 12), BlockVector3.at(18, 70, 18))
        neighborPlot.priority = 5
        neighborPlot.setFlag(Flags.BUILD, StateFlag.State.DENY)

        val applicable = RegionResultSet(setOf(ownPlot, neighborPlot), null)
        val result = WorldGuardDelegate.evaluateApplicableRegions(candidate, applicable, null, localPlayer, null)

        assertIs<ProtectionResult.Denied>(result)
    }

    @Test
    fun `allows when candidate is fully enclosed by higher-priority allowed plot inside denied city`() {
        val playerUuid = UUID.randomUUID()
        val localPlayer = mockLocalPlayer(playerUuid)
        val candidate =
            ProtectedCuboidRegion("__zoneambience_check__", true, BlockVector3.at(2, 65, 2), BlockVector3.at(6, 68, 6))

        val city = ProtectedCuboidRegion("city", BlockVector3.at(-100, 0, -100), BlockVector3.at(100, 256, 100))
        city.priority = 0
        city.setFlag(Flags.BUILD, StateFlag.State.DENY)

        val ownPlot = ProtectedCuboidRegion("own_plot", BlockVector3.at(0, 64, 0), BlockVector3.at(10, 72, 10))
        ownPlot.priority = 10
        ownPlot.owners.addPlayer(playerUuid)
        ownPlot.setFlag(Flags.BUILD, StateFlag.State.ALLOW)

        val applicable = RegionResultSet(setOf(city, ownPlot), null)
        val result = WorldGuardDelegate.evaluateApplicableRegions(candidate, applicable, null, localPlayer, null)

        assertIs<ProtectionResult.Allowed>(result)
    }

    @Test
    fun `fallback allows when WorldGuard is not installed`() {
        val pluginManager = Mockito.mock(PluginManager::class.java)
        Mockito.`when`(pluginManager.getPlugin("WorldGuard")).thenReturn(null)
        val server = Mockito.mock(Server::class.java)
        Mockito.`when`(server.pluginManager).thenReturn(pluginManager)
        val plugin = Mockito.mock(JavaPlugin::class.java)
        Mockito.`when`(plugin.server).thenReturn(server)

        val player = Mockito.mock(Player::class.java)
        Mockito.`when`(player.hasPermission("zoneambience.admin")).thenReturn(false)
        val world = Mockito.mock(World::class.java)

        val hook = WorldGuardHook(plugin)
        val result = hook.canModifyArea(player, world, AreaShape.Box.of(0, 64, 0, 10, 70, 10))
        assertIs<ProtectionResult.Allowed>(result)
    }
}
