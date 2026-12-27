package com.ququla89.zoneambience.gui

import com.ququla89.zoneambience.item.ParticleItemFactory
import com.ququla89.zoneambience.model.AreaShape
import com.ququla89.zoneambience.model.ParticleArea
import com.ququla89.zoneambience.model.ParticleEffectConfig
import com.ququla89.zoneambience.model.resolveMaterialSafely
import com.ququla89.zoneambience.selection.AreaLimitValidator
import com.ququla89.zoneambience.selection.SelectionManager
import com.ququla89.zoneambience.service.AreaService
import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.PlayerInventory
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AreaGuiManagerSecurityTest {
    private fun sampleArea(ownerUuid: UUID, createdFromItem: Boolean): ParticleArea = ParticleArea(
        id = "gui_area",
        name = "gui_area",
        worldName = "world",
        ownerUuid = ownerUuid,
        ownerName = "QuQuLa89",
        shape = AreaShape.Box.of(0, 64, 0, 5, 70, 5),
        effect = ParticleEffectConfig(),
        createdFromItem = createdFromItem,
    )

    private fun mockPlayer(uuid: UUID, hasWand: Boolean, hasAdmin: Boolean): Player {
        val player = Mockito.mock(Player::class.java)
        val playerInv = Mockito.mock(PlayerInventory::class.java)
        Mockito.`when`(playerInv.firstEmpty()).thenReturn(0)
        Mockito.`when`(player.uniqueId).thenReturn(uuid)
        Mockito.`when`(player.name).thenReturn("QuQuLa89")
        Mockito.`when`(player.inventory).thenReturn(playerInv)
        Mockito.`when`(player.hasPermission("zoneambience.wand")).thenReturn(hasWand)
        Mockito.`when`(player.hasPermission("zoneambience.admin")).thenReturn(hasAdmin)
        return player
    }

    @Test
    fun `canEdit requires wand permission for owner or admin permission`() {
        val ownerUuid = UUID.randomUUID()
        val otherUuid = UUID.randomUUID()
        val area = sampleArea(ownerUuid, createdFromItem = true)
        val manager =
            AreaGuiManager(
                areaService = Mockito.mock(AreaService::class.java),
                itemFactory = Mockito.mock(ParticleItemFactory::class.java),
                selectionManager = SelectionManager(),
                limitValidator = Mockito.mock(AreaLimitValidator::class.java),
            )

        assertFalse(manager.canEdit(mockPlayer(ownerUuid, hasWand = false, hasAdmin = false), area))
        assertTrue(manager.canEdit(mockPlayer(ownerUuid, hasWand = true, hasAdmin = false), area))
        assertTrue(manager.canEdit(mockPlayer(otherUuid, hasWand = false, hasAdmin = true), area))
        assertFalse(manager.canEdit(mockPlayer(otherUuid, hasWand = true, hasAdmin = false), area))
    }

    @Test
    fun `handleEditorClick closes inventory and blocks action when owner lacks wand permission`() {
        val ownerUuid = UUID.randomUUID()
        val area = sampleArea(ownerUuid, createdFromItem = true)
        val areaService = Mockito.mock(AreaService::class.java)
        Mockito.`when`(areaService.findById(area.id)).thenReturn(area)
        val itemFactory = Mockito.mock(ParticleItemFactory::class.java)
        val manager =
            AreaGuiManager(
                areaService = areaService,
                itemFactory = itemFactory,
                selectionManager = SelectionManager(),
                limitValidator = Mockito.mock(AreaLimitValidator::class.java),
            )

        val player = mockPlayer(ownerUuid, hasWand = false, hasAdmin = false)
        val holder = AreaEditorHolder(areaId = area.id, confirmDelete = true)
        val inv = Mockito.mock(Inventory::class.java)

        manager.handleEditorClick(player, holder, inv, AreaGuiManager.SLOT_DELETE, isRightClick = false)

        Mockito.verify(player).closeInventory()
        Mockito.verify(areaService, Mockito.never()).deleteArea(area.id, ownerUuid, "QuQuLa89")
    }

    @Test
    fun `handleEditorClick rejects reclaim when area was not created from item`() {
        val ownerUuid = UUID.randomUUID()
        val area = sampleArea(ownerUuid, createdFromItem = false)
        val areaService = Mockito.mock(AreaService::class.java)
        Mockito.`when`(areaService.findById(area.id)).thenReturn(area)
        val itemFactory = Mockito.mock(ParticleItemFactory::class.java)
        val manager =
            AreaGuiManager(
                areaService = areaService,
                itemFactory = itemFactory,
                selectionManager = SelectionManager(),
                limitValidator = Mockito.mock(AreaLimitValidator::class.java),
            )

        val player = mockPlayer(ownerUuid, hasWand = true, hasAdmin = false)
        val holder = AreaEditorHolder(areaId = area.id, confirmReclaim = true)
        val inv = Mockito.mock(Inventory::class.java)

        manager.handleEditorClick(player, holder, inv, AreaGuiManager.SLOT_RECLAIM, isRightClick = false)

        assertFalse(holder.confirmReclaim)
        Mockito.verify(areaService, Mockito.never()).reclaimArea(area.id, ownerUuid, "QuQuLa89")
        Mockito.verifyNoInteractions(itemFactory)
        Mockito.verify(player.inventory, Mockito.never()).addItem(any(ItemStack::class.java))
    }

    @Test
    fun `handleEditorClick allows reclaim when area was created from item`() {
        val ownerUuid = UUID.randomUUID()
        val area = sampleArea(ownerUuid, createdFromItem = true)
        val areaService = Mockito.mock(AreaService::class.java)
        Mockito.`when`(areaService.findById(area.id)).thenReturn(area)
        Mockito.`when`(areaService.reclaimArea(area.id, ownerUuid, "QuQuLa89")).thenReturn(area)

        val effectItem = Mockito.mock(ItemStack::class.java)
        val itemFactory = Mockito.mock(ParticleItemFactory::class.java)
        Mockito.`when`(itemFactory.createEffectItem(area.effect, 1)).thenReturn(effectItem)

        val manager =
            AreaGuiManager(
                areaService = areaService,
                itemFactory = itemFactory,
                selectionManager = SelectionManager(),
                limitValidator = Mockito.mock(AreaLimitValidator::class.java),
            )

        val player = mockPlayer(ownerUuid, hasWand = true, hasAdmin = false)
        val holder = AreaEditorHolder(areaId = area.id, confirmReclaim = true)
        val inv = Mockito.mock(Inventory::class.java)

        manager.handleEditorClick(player, holder, inv, AreaGuiManager.SLOT_RECLAIM, isRightClick = false)

        Mockito.verify(areaService).reclaimArea(area.id, ownerUuid, "QuQuLa89")
        Mockito.verify(itemFactory).createEffectItem(area.effect, 1)
        Mockito.verify(player.inventory).addItem(effectItem)
    }

    @Test
    fun `openEditor hides reclaim button when createdFromItem is false and shows it when true`() {
        val ownerUuid = UUID.randomUUID()
        val manager =
            AreaGuiManager(
                areaService = Mockito.mock(AreaService::class.java),
                itemFactory = Mockito.mock(ParticleItemFactory::class.java),
                selectionManager = SelectionManager(),
                limitValidator = Mockito.mock(AreaLimitValidator::class.java),
                buttonFactory = { material, _, _, _ ->
                    Mockito.mock(ItemStack::class.java).also {
                        Mockito.`when`(it.type).thenReturn(material)
                    }
                },
            )
        val player = mockPlayer(ownerUuid, hasWand = true, hasAdmin = false)

        val slots = mutableMapOf<Int, ItemStack>()
        val inv = Mockito.mock(Inventory::class.java)
        Mockito.doAnswer { invocation ->
            slots[invocation.getArgument(0)] = invocation.getArgument(1)
            null
        }.`when`(inv).setItem(anyInt(), any(ItemStack::class.java))

        val effectTypesClass = Class.forName("com.ququla89.zoneambience.model.EffectTypesKt")
        Mockito.mockStatic(Bukkit::class.java).use { bukkit ->
            Mockito.mockStatic(effectTypesClass).use { effectTypes ->
                bukkit.`when`<Inventory> {
                    Bukkit.createInventory(any(InventoryHolder::class.java), anyInt(), any(Component::class.java))
                }.thenReturn(inv)
                effectTypes.`when`<Material> {
                    resolveMaterialSafely(anyString(), anyString())
                }.thenReturn(Material.PAPER)

                slots.clear()
                manager.openEditor(player, sampleArea(ownerUuid, createdFromItem = false))
                assertEquals(Material.BLACK_STAINED_GLASS_PANE, slots[AreaGuiManager.SLOT_RECLAIM]?.type)

                slots.clear()
                manager.openEditor(player, sampleArea(ownerUuid, createdFromItem = true))
                assertEquals(Material.CHEST, slots[AreaGuiManager.SLOT_RECLAIM]?.type)
            }
        }
    }
}
