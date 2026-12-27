package com.ququla89.zoneambience.selection

import com.ququla89.zoneambience.integration.WorldGuardHook
import com.ququla89.zoneambience.model.AreaShape
import com.ququla89.zoneambience.service.AreaService
import org.bukkit.Server
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.plugin.PluginManager
import org.bukkit.plugin.java.JavaPlugin
import org.mockito.Mockito
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertIs

class AreaLimitValidatorTest {
    private val defaultLimits =
        AreaLimitsConfig(
            maxAreasPerPlayer = 10,
            maxBoxSide = 64,
            maxBoxVolume = 65_536L,
            maxCylinderRadius = 32.0,
            maxCylinderHeight = 64,
        )

    private fun createValidator(): Pair<AreaLimitValidator, PluginManager> {
        val pluginManager = Mockito.mock(PluginManager::class.java)
        Mockito.`when`(pluginManager.getPlugin("WorldGuard")).thenReturn(null)
        val server = Mockito.mock(Server::class.java)
        Mockito.`when`(server.pluginManager).thenReturn(pluginManager)
        val plugin = Mockito.mock(JavaPlugin::class.java)
        Mockito.`when`(plugin.server).thenReturn(server)

        val areaService = Mockito.mock(AreaService::class.java)
        val worldGuardHook = WorldGuardHook(plugin)
        return AreaLimitValidator(defaultLimits, areaService, worldGuardHook) to pluginManager
    }

    private fun mockRegularPlayer(): Player {
        val player = Mockito.mock(Player::class.java)
        Mockito.`when`(player.uniqueId).thenReturn(UUID.randomUUID())
        Mockito.`when`(player.hasPermission("zoneambience.admin")).thenReturn(false)
        return player
    }

    @Test
    fun `rejects cylinder with extreme int bounds instead of overflowing height`() {
        val (validator, pluginManager) = createValidator()
        val player = mockRegularPlayer()
        val world = Mockito.mock(World::class.java)
        val maliciousCylinder =
            AreaShape.Cylinder.of(
                centerX = 0.5,
                centerZ = 0.5,
                y1 = -2_147_483_640,
                y2 = Int.MAX_VALUE,
                radius = 5.0,
            )

        val result = validator.validateShapeAndProtection(player, world, maliciousCylinder)
        assertIs<ValidationResult.Error>(result)
        Mockito.verifyNoInteractions(pluginManager)
    }

    @Test
    fun `rejects box with extreme int bounds instead of overflowing maxSide`() {
        val (validator, pluginManager) = createValidator()
        val player = mockRegularPlayer()
        val world = Mockito.mock(World::class.java)
        val maliciousBox =
            AreaShape.Box.of(
                x1 = Int.MIN_VALUE,
                y1 = 64,
                z1 = 0,
                x2 = Int.MAX_VALUE,
                y2 = 64,
                z2 = 0,
            )

        val result = validator.validateShapeAndProtection(player, world, maliciousBox)
        assertIs<ValidationResult.Error>(result)
        Mockito.verifyNoInteractions(pluginManager)
    }

    @Test
    fun `allows cylinder within configured limits`() {
        val (validator, pluginManager) = createValidator()
        val player = mockRegularPlayer()
        val world = Mockito.mock(World::class.java)
        val validCylinder =
            AreaShape.Cylinder.of(
                centerX = 0.5,
                centerZ = 0.5,
                y1 = 64,
                y2 = 127,
                radius = 16.0,
            )

        val result = validator.validateShapeAndProtection(player, world, validCylinder)
        assertIs<ValidationResult.Ok>(result)
        Mockito.verify(pluginManager).getPlugin("WorldGuard")
    }
}
