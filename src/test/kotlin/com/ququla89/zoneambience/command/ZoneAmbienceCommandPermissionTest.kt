package com.ququla89.zoneambience.command

import com.ququla89.zoneambience.engine.AreaVisualizer
import com.ququla89.zoneambience.engine.ParticleRenderEngine
import com.ququla89.zoneambience.gui.AreaGuiManager
import com.ququla89.zoneambience.item.ParticleItemFactory
import com.ququla89.zoneambience.model.AreaShape
import com.ququla89.zoneambience.model.ParticleArea
import com.ququla89.zoneambience.model.ParticleEffectConfig
import com.ququla89.zoneambience.selection.AreaLimitValidator
import com.ququla89.zoneambience.selection.SelectionManager
import com.ququla89.zoneambience.service.AreaService
import org.bukkit.command.Command
import org.bukkit.entity.Player
import org.mockito.Mockito
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ZoneAmbienceCommandPermissionTest {
    private fun sampleArea(ownerUuid: UUID, id: String = "my_area"): ParticleArea = ParticleArea(
        id = id,
        name = id,
        worldName = "world",
        ownerUuid = ownerUuid,
        ownerName = "QuQuLa89",
        shape = AreaShape.Box.of(0, 64, 0, 5, 70, 5),
        effect = ParticleEffectConfig(),
        createdFromItem = true,
    )

    private fun mockPlayer(uuid: UUID, hasWand: Boolean, hasAdmin: Boolean): Player {
        val player = Mockito.mock(Player::class.java)
        Mockito.`when`(player.uniqueId).thenReturn(uuid)
        Mockito.`when`(player.name).thenReturn("QuQuLa89")
        Mockito.`when`(player.hasPermission("zoneambience.wand")).thenReturn(hasWand)
        Mockito.`when`(player.hasPermission("zoneambience.admin")).thenReturn(hasAdmin)
        return player
    }

    private fun createCommand(areaService: AreaService, guiManager: AreaGuiManager): ZoneAmbienceCommand =
        ZoneAmbienceCommand(
            areaService = areaService,
            selectionManager = SelectionManager(),
            limitValidator = Mockito.mock(AreaLimitValidator::class.java),
            itemFactory = Mockito.mock(ParticleItemFactory::class.java),
            renderEngine = Mockito.mock(ParticleRenderEngine::class.java),
            visualizer = Mockito.mock(AreaVisualizer::class.java),
            guiManager = guiManager,
        )

    @Test
    fun `edit rejects owner without wand or admin permission`() {
        val ownerUuid = UUID.randomUUID()
        val area = sampleArea(ownerUuid)
        val areaService = Mockito.mock(AreaService::class.java)
        Mockito.`when`(areaService.findByIdOrName(area.id)).thenReturn(area)
        val guiManager = Mockito.mock(AreaGuiManager::class.java)
        val command = createCommand(areaService, guiManager)
        val player = mockPlayer(ownerUuid, hasWand = false, hasAdmin = false)

        command.onCommand(player, Mockito.mock(Command::class.java), "zamb", arrayOf("edit", area.id))

        Mockito.verifyNoInteractions(guiManager)
    }

    @Test
    fun `edit allows owner with wand permission and admin without wand permission`() {
        val ownerUuid = UUID.randomUUID()
        val adminUuid = UUID.randomUUID()
        val area = sampleArea(ownerUuid)
        val areaService = Mockito.mock(AreaService::class.java)
        Mockito.`when`(areaService.findByIdOrName(area.id)).thenReturn(area)
        val guiManager = Mockito.mock(AreaGuiManager::class.java)
        val command = createCommand(areaService, guiManager)
        val bukkitCmd = Mockito.mock(Command::class.java)

        val ownerWithWand = mockPlayer(ownerUuid, hasWand = true, hasAdmin = false)
        command.onCommand(ownerWithWand, bukkitCmd, "zamb", arrayOf("edit", area.id))
        Mockito.verify(guiManager).openEditor(ownerWithWand, area)

        val adminWithoutWand = mockPlayer(adminUuid, hasWand = false, hasAdmin = true)
        command.onCommand(adminWithoutWand, bukkitCmd, "zamb", arrayOf("edit", area.id))
        Mockito.verify(guiManager).openEditor(adminWithoutWand, area)
    }

    @Test
    fun `remove rejects owner without wand or admin permission`() {
        val ownerUuid = UUID.randomUUID()
        val area = sampleArea(ownerUuid)
        val areaService = Mockito.mock(AreaService::class.java)
        Mockito.`when`(areaService.findByIdOrName(area.id)).thenReturn(area)
        val command = createCommand(areaService, Mockito.mock(AreaGuiManager::class.java))
        val player = mockPlayer(ownerUuid, hasWand = false, hasAdmin = false)

        command.onCommand(player, Mockito.mock(Command::class.java), "zamb", arrayOf("remove", area.id))

        Mockito.verify(areaService, Mockito.never()).deleteArea(area.id, ownerUuid, "QuQuLa89")
    }

    @Test
    fun `remove allows owner with wand permission and admin without wand permission`() {
        val ownerUuid = UUID.randomUUID()
        val adminUuid = UUID.randomUUID()
        val area = sampleArea(ownerUuid)
        val areaService = Mockito.mock(AreaService::class.java)
        Mockito.`when`(areaService.findByIdOrName(area.id)).thenReturn(area)
        val command = createCommand(areaService, Mockito.mock(AreaGuiManager::class.java))
        val bukkitCmd = Mockito.mock(Command::class.java)

        val ownerWithWand = mockPlayer(ownerUuid, hasWand = true, hasAdmin = false)
        command.onCommand(ownerWithWand, bukkitCmd, "zamb", arrayOf("remove", area.id))
        Mockito.verify(areaService).deleteArea(area.id, ownerUuid, "QuQuLa89")

        val adminWithoutWand = mockPlayer(adminUuid, hasWand = false, hasAdmin = true)
        command.onCommand(adminWithoutWand, bukkitCmd, "zamb", arrayOf("remove", area.id))
        Mockito.verify(areaService).deleteArea(area.id, adminUuid, "QuQuLa89")
    }

    @Test
    fun `tab complete hides own areas for edit and remove when wand permission is revoked`() {
        val ownerUuid = UUID.randomUUID()
        val area = sampleArea(ownerUuid)
        val areaService = Mockito.mock(AreaService::class.java)
        Mockito.`when`(areaService.allAreas()).thenReturn(listOf(area))
        val command = createCommand(areaService, Mockito.mock(AreaGuiManager::class.java))
        val bukkitCmd = Mockito.mock(Command::class.java)

        val revokedOwner = mockPlayer(ownerUuid, hasWand = false, hasAdmin = false)
        assertTrue(command.onTabComplete(revokedOwner, bukkitCmd, "zamb", arrayOf("edit", "")).isEmpty())
        assertTrue(command.onTabComplete(revokedOwner, bukkitCmd, "zamb", arrayOf("remove", "")).isEmpty())

        val permittedOwner = mockPlayer(ownerUuid, hasWand = true, hasAdmin = false)
        assertEquals(listOf(area.name), command.onTabComplete(permittedOwner, bukkitCmd, "zamb", arrayOf("edit", "")))
    }
}
