package com.ququla89.zoneambience.listener

import com.ququla89.zoneambience.engine.AreaVisualizer
import com.ququla89.zoneambience.gui.AreaGuiManager
import com.ququla89.zoneambience.item.ParticleItemFactory
import com.ququla89.zoneambience.model.AreaShape
import com.ququla89.zoneambience.model.ParticleArea
import com.ququla89.zoneambience.model.ParticleEffectConfig
import com.ququla89.zoneambience.selection.AreaLimitValidator
import com.ququla89.zoneambience.selection.SelectionManager
import com.ququla89.zoneambience.service.AreaService
import org.bukkit.block.BlockFace
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.mockito.Mockito
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals

class WandAndItemUseListenerPermissionTest {
    private fun sampleArea(ownerUuid: UUID): ParticleArea = ParticleArea(
        id = "center_area",
        name = "center_area",
        worldName = "world",
        ownerUuid = ownerUuid,
        ownerName = "QuQuLa89",
        shape = AreaShape.Box.of(0, 64, 0, 5, 70, 5),
        effect = ParticleEffectConfig(),
        createdFromItem = true,
    )

    private fun createListener(visualizer: AreaVisualizer, guiManager: AreaGuiManager): WandAndItemUseListener =
        WandAndItemUseListener(
            itemFactory = Mockito.mock(ParticleItemFactory::class.java),
            selectionManager = SelectionManager(),
            areaService = Mockito.mock(AreaService::class.java),
            limitValidator = Mockito.mock(AreaLimitValidator::class.java),
            visualizer = visualizer,
            guiManager = guiManager,
        )

    private fun sneakingRightClickEvent(player: Player): PlayerInteractEvent = PlayerInteractEvent(
        player,
        Action.RIGHT_CLICK_AIR,
        null,
        null,
        BlockFace.SELF,
        EquipmentSlot.HAND,
    )

    @Test
    fun `center marker interaction rejects owner without wand or admin permission`() {
        val ownerUuid = UUID.randomUUID()
        val area = sampleArea(ownerUuid)
        val player = Mockito.mock(Player::class.java)
        Mockito.`when`(player.uniqueId).thenReturn(ownerUuid)
        Mockito.`when`(player.isSneaking).thenReturn(true)
        Mockito.`when`(player.hasPermission("zoneambience.wand")).thenReturn(false)
        Mockito.`when`(player.hasPermission("zoneambience.admin")).thenReturn(false)

        val visualizer = Mockito.mock(AreaVisualizer::class.java)
        Mockito.`when`(visualizer.findTargetedAreaCenter(player)).thenReturn(area)
        val guiManager = Mockito.mock(AreaGuiManager::class.java)
        val listener = createListener(visualizer, guiManager)

        val event = sneakingRightClickEvent(player)
        listener.onInteract(event)

        assertEquals(Event.Result.DENY, event.useItemInHand())
        Mockito.verifyNoInteractions(guiManager)
    }

    @Test
    fun `center marker interaction opens editor for owner with wand permission`() {
        val ownerUuid = UUID.randomUUID()
        val area = sampleArea(ownerUuid)
        val player = Mockito.mock(Player::class.java)
        Mockito.`when`(player.uniqueId).thenReturn(ownerUuid)
        Mockito.`when`(player.isSneaking).thenReturn(true)
        Mockito.`when`(player.hasPermission("zoneambience.wand")).thenReturn(true)
        Mockito.`when`(player.hasPermission("zoneambience.admin")).thenReturn(false)

        val visualizer = Mockito.mock(AreaVisualizer::class.java)
        Mockito.`when`(visualizer.findTargetedAreaCenter(player)).thenReturn(area)
        val guiManager = Mockito.mock(AreaGuiManager::class.java)
        val listener = createListener(visualizer, guiManager)

        val event = sneakingRightClickEvent(player)
        listener.onInteract(event)

        assertEquals(Event.Result.DENY, event.useItemInHand())
        Mockito.verify(guiManager).openEditor(player, area)
    }

    @Test
    fun `center marker interaction opens editor for admin without wand permission`() {
        val ownerUuid = UUID.randomUUID()
        val adminUuid = UUID.randomUUID()
        val area = sampleArea(ownerUuid)
        val admin = Mockito.mock(Player::class.java)
        Mockito.`when`(admin.uniqueId).thenReturn(adminUuid)
        Mockito.`when`(admin.isSneaking).thenReturn(true)
        Mockito.`when`(admin.hasPermission("zoneambience.wand")).thenReturn(false)
        Mockito.`when`(admin.hasPermission("zoneambience.admin")).thenReturn(true)

        val visualizer = Mockito.mock(AreaVisualizer::class.java)
        Mockito.`when`(visualizer.findTargetedAreaCenter(admin)).thenReturn(area)
        val guiManager = Mockito.mock(AreaGuiManager::class.java)
        val listener = createListener(visualizer, guiManager)

        val event = sneakingRightClickEvent(admin)
        listener.onInteract(event)

        assertEquals(Event.Result.DENY, event.useItemInHand())
        Mockito.verify(guiManager).openEditor(admin, area)
    }
}
