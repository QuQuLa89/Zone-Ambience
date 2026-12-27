package com.ququla89.zoneambience.command

import com.ququla89.zoneambience.engine.AreaVisualizer
import com.ququla89.zoneambience.engine.ParticleRenderEngine
import com.ququla89.zoneambience.gui.AreaGuiManager
import com.ququla89.zoneambience.item.ParticleItemFactory
import com.ququla89.zoneambience.selection.AreaLimitValidator
import com.ququla89.zoneambience.selection.SelectionManager
import com.ququla89.zoneambience.service.AreaService
import org.bukkit.World
import org.bukkit.command.Command
import org.bukkit.entity.Player
import org.mockito.Mockito
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ZoneAmbienceCommandHeightTest {
    private fun createCommand(selectionManager: SelectionManager): ZoneAmbienceCommand = ZoneAmbienceCommand(
        areaService = Mockito.mock(AreaService::class.java),
        selectionManager = selectionManager,
        limitValidator = Mockito.mock(AreaLimitValidator::class.java),
        itemFactory = Mockito.mock(ParticleItemFactory::class.java),
        renderEngine = Mockito.mock(ParticleRenderEngine::class.java),
        visualizer = Mockito.mock(AreaVisualizer::class.java),
        guiManager = Mockito.mock(AreaGuiManager::class.java),
    )

    private fun mockPlayer(minHeight: Int = -64, maxHeight: Int = 320): Pair<Player, UUID> {
        val uuid = UUID.randomUUID()
        val world = Mockito.mock(World::class.java)
        Mockito.`when`(world.name).thenReturn("world")
        Mockito.`when`(world.minHeight).thenReturn(minHeight)
        Mockito.`when`(world.maxHeight).thenReturn(maxHeight)

        val player = Mockito.mock(Player::class.java)
        Mockito.`when`(player.uniqueId).thenReturn(uuid)
        Mockito.`when`(player.world).thenReturn(world)
        Mockito.`when`(player.hasPermission("zoneambience.wand")).thenReturn(true)
        return player to uuid
    }

    @Test
    fun `rejects height values outside world height bounds`() {
        val selectionManager = SelectionManager()
        val command = createCommand(selectionManager)
        val bukkitCmd = Mockito.mock(Command::class.java)
        val (player, uuid) = mockPlayer(minHeight = -64, maxHeight = 320)

        command.onCommand(player, bukkitCmd, "zamb", arrayOf("height", "-2147483640", "2147483647"))
        assertNull(selectionManager.get(uuid))

        command.onCommand(player, bukkitCmd, "zamb", arrayOf("height", "-65", "100"))
        assertNull(selectionManager.get(uuid))

        command.onCommand(player, bukkitCmd, "zamb", arrayOf("height", "0", "321"))
        assertNull(selectionManager.get(uuid))
    }

    @Test
    fun `accepts height values within world height bounds`() {
        val selectionManager = SelectionManager()
        val command = createCommand(selectionManager)
        val bukkitCmd = Mockito.mock(Command::class.java)
        val (player, uuid) = mockPlayer(minHeight = -64, maxHeight = 320)

        command.onCommand(player, bukkitCmd, "zamb", arrayOf("height", "-64", "320"))
        val selection = selectionManager.get(uuid)
        assertEquals(-64, selection?.cylinderMinY)
        assertEquals(320, selection?.cylinderMaxY)
    }
}
