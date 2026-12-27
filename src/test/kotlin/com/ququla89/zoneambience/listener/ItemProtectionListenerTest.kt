package com.ququla89.zoneambience.listener

import com.ququla89.zoneambience.item.ParticleItemFactory
import org.bukkit.block.Block
import org.bukkit.block.Crafter
import org.bukkit.event.block.CrafterCraftEvent
import org.bukkit.inventory.CraftingRecipe
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import org.mockito.Mockito
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ItemProtectionListenerTest {
    @Test
    fun `cancels crafter craft event when crafter contains a managed item`() {
        val itemFactory = Mockito.mock(ParticleItemFactory::class.java)
        val listener = ItemProtectionListener(itemFactory)

        val wandItem = Mockito.mock(ItemStack::class.java)
        val normalItem = Mockito.mock(ItemStack::class.java)
        Mockito.`when`(itemFactory.isManagedItem(wandItem)).thenReturn(true)
        Mockito.`when`(itemFactory.isManagedItem(normalItem)).thenReturn(false)

        val inventory = Mockito.mock(Inventory::class.java)
        Mockito.`when`(inventory.contents).thenReturn(arrayOf(null, normalItem, wandItem))

        val crafter = Mockito.mock(Crafter::class.java)
        Mockito.`when`(crafter.inventory).thenReturn(inventory)

        val block = Mockito.mock(Block::class.java)
        Mockito.`when`(block.state).thenReturn(crafter)

        val recipe = Mockito.mock(CraftingRecipe::class.java)
        val resultItem = Mockito.mock(ItemStack::class.java)
        val event = CrafterCraftEvent(block, recipe, resultItem)

        listener.onCrafterCraft(event)
        assertTrue(event.isCancelled)
    }

    @Test
    fun `allows crafter craft event when crafter contains only normal items`() {
        val itemFactory = Mockito.mock(ParticleItemFactory::class.java)
        val listener = ItemProtectionListener(itemFactory)

        val normalItem = Mockito.mock(ItemStack::class.java)
        Mockito.`when`(itemFactory.isManagedItem(normalItem)).thenReturn(false)

        val inventory = Mockito.mock(Inventory::class.java)
        Mockito.`when`(inventory.contents).thenReturn(arrayOf(normalItem, null))

        val crafter = Mockito.mock(Crafter::class.java)
        Mockito.`when`(crafter.inventory).thenReturn(inventory)

        val block = Mockito.mock(Block::class.java)
        Mockito.`when`(block.state).thenReturn(crafter)

        val recipe = Mockito.mock(CraftingRecipe::class.java)
        val resultItem = Mockito.mock(ItemStack::class.java)
        val event = CrafterCraftEvent(block, recipe, resultItem)

        listener.onCrafterCraft(event)
        assertFalse(event.isCancelled)
    }
}
