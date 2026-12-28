package com.ququla89.zoneambience.storage

import com.ququla89.zoneambience.model.AreaShape
import com.ququla89.zoneambience.model.ParticleArea
import com.ququla89.zoneambience.model.ParticleEffectConfig
import org.bukkit.Server
import org.bukkit.plugin.Plugin
import org.bukkit.scheduler.BukkitScheduler
import org.bukkit.scheduler.BukkitTask
import org.junit.jupiter.api.io.TempDir
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mockito
import java.io.File
import java.nio.file.Path
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class YamlAreaRepositoryAsyncTest {
    @TempDir
    lateinit var tempDir: Path

    private fun sampleArea(id: String, name: String = id): ParticleArea = ParticleArea(
        id = id,
        name = name,
        worldName = "world",
        ownerUuid = UUID.randomUUID(),
        ownerName = "QuQuLa89",
        shape = AreaShape.Box.of(0, 64, 0, 5, 70, 5),
        effect = ParticleEffectConfig(),
        createdFromItem = false,
        createdAt = 1000L,
        updatedAt = 1000L,
    )

    private data class SchedulerHarness(
        val plugin: Plugin,
        val scheduler: BukkitScheduler,
        val laterTasks: MutableList<Runnable>,
        val asyncTasks: MutableList<Runnable>,
        val laterBukkitTasks: MutableList<BukkitTask>,
    )

    private fun createSchedulerHarness(): SchedulerHarness {
        val plugin = Mockito.mock(Plugin::class.java)
        val server = Mockito.mock(Server::class.java)
        val scheduler = Mockito.mock(BukkitScheduler::class.java)
        val laterTasks = mutableListOf<Runnable>()
        val asyncTasks = mutableListOf<Runnable>()
        val laterBukkitTasks = mutableListOf<BukkitTask>()

        Mockito.`when`(plugin.isEnabled).thenReturn(true)
        Mockito.`when`(plugin.server).thenReturn(server)
        Mockito.`when`(server.scheduler).thenReturn(scheduler)

        Mockito.`when`(
            scheduler.runTaskLater(
                Mockito.eq(plugin),
                any(Runnable::class.java),
                anyLong(),
            ),
        ).thenAnswer { invocation ->
            val runnable = invocation.getArgument<Runnable>(1)
            laterTasks.add(runnable)
            val task = Mockito.mock(BukkitTask::class.java)
            laterBukkitTasks.add(task)
            task
        }

        Mockito.`when`(
            scheduler.runTaskAsynchronously(
                Mockito.eq(plugin),
                any(Runnable::class.java),
            ),
        ).thenAnswer { invocation ->
            val runnable = invocation.getArgument<Runnable>(1)
            asyncTasks.add(runnable)
            Mockito.mock(BukkitTask::class.java)
        }

        return SchedulerHarness(plugin, scheduler, laterTasks, asyncTasks, laterBukkitTasks)
    }

    @Test
    fun `debounces multiple writes and persists latest snapshot asynchronously`() {
        val harness = createSchedulerHarness()
        val repo = YamlAreaRepository(tempDir.toFile(), null, harness.plugin, debounceTicks = 20L)

        repo.saveAreas(listOf(sampleArea("first")))
        repo.saveAreas(listOf(sampleArea("first"), sampleArea("second")))
        repo.savePreferences(setOf(UUID.randomUUID()))

        // Debounced: only one delayed task scheduled and nothing written to disk yet
        assertEquals(1, harness.laterTasks.size)
        assertEquals(0, harness.asyncTasks.size)
        assertFalse(File(tempDir.toFile(), "areas.yml").exists())

        // Fire debounce timer -> dispatches async write task
        harness.laterTasks.removeFirst().run()
        assertEquals(1, harness.asyncTasks.size)
        assertFalse(File(tempDir.toFile(), "areas.yml").exists())

        // Execute async write -> latest snapshot is written
        harness.asyncTasks.removeFirst().run()
        assertTrue(File(tempDir.toFile(), "areas.yml").exists())
        val loaded = YamlAreaRepository(tempDir.toFile()).load()
        assertEquals(listOf("first", "second"), loaded.areas.map { it.id })
        assertEquals(1, loaded.disabledPlayers.size)
    }

    @Test
    fun `flushSync cancels pending debounce task and writes synchronously`() {
        val harness = createSchedulerHarness()
        val repo = YamlAreaRepository(tempDir.toFile(), null, harness.plugin, debounceTicks = 20L)

        repo.saveAreas(listOf(sampleArea("shutdown_area")))
        assertEquals(1, harness.laterBukkitTasks.size)
        assertFalse(File(tempDir.toFile(), "areas.yml").exists())

        repo.flushSync()

        Mockito.verify(harness.laterBukkitTasks.first()).cancel()
        assertTrue(File(tempDir.toFile(), "areas.yml").exists())
        val loaded = YamlAreaRepository(tempDir.toFile()).load()
        assertEquals(listOf("shutdown_area"), loaded.areas.map { it.id })
    }

    @Test
    fun `stale async task cannot overwrite newer flushSync data`() {
        val harness = createSchedulerHarness()
        val repo = YamlAreaRepository(tempDir.toFile(), null, harness.plugin, debounceTicks = 20L)

        // Generation 1 queued and dispatched to async (not yet executed)
        repo.saveAreas(listOf(sampleArea("v1")))
        harness.laterTasks.removeFirst().run()
        assertEquals(1, harness.asyncTasks.size)
        val staleAsyncTask = harness.asyncTasks.removeFirst()

        // Generation 2 written synchronously via flushSync
        repo.saveAreas(listOf(sampleArea("v2")))
        repo.flushSync()

        // Stale async task finally runs later -> must NOT overwrite v2 with v1
        staleAsyncTask.run()

        val loaded = YamlAreaRepository(tempDir.toFile()).load()
        assertEquals(listOf("v2"), loaded.areas.map { it.id })
    }
}
