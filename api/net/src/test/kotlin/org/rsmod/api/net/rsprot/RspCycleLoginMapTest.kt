package org.rsmod.api.net.rsprot

import net.rsprot.crypto.xtea.XteaKey
import net.rsprot.protocol.common.client.OldSchoolClientType
import net.rsprot.protocol.game.outgoing.map.RebuildLogin
import net.rsprot.protocol.game.outgoing.map.RebuildNormal
import net.rsprot.protocol.game.outgoing.map.RebuildRegion
import net.rsprot.protocol.game.outgoing.map.StaticRebuildMessage
import net.rsprot.protocol.game.outgoing.map.util.XteaProvider
import net.rsprot.protocol.message.OutgoingGameMessage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.rsmod.api.game.process.player.PlayerBuildAreaProcessor
import org.rsmod.api.game.process.player.PlayerRegionProcessor
import org.rsmod.api.registry.region.RegionRegistry
import org.rsmod.api.registry.region.RegionRegistryResult
import org.rsmod.api.testing.factory.collisionFactory
import org.rsmod.api.testing.factory.locRegistryFactory
import org.rsmod.api.testing.factory.locTypeListFactory
import org.rsmod.api.testing.factory.regionRegistryFactory
import org.rsmod.game.entity.Player
import org.rsmod.game.entity.util.PathingEntityCommon
import org.rsmod.game.map.LocZoneStorage
import org.rsmod.game.type.obj.ObjTypeList
import org.rsmod.map.CoordGrid

class RspCycleLoginMapTest {
    private val lobby = CoordGrid(3660, 3222, 0)

    @ParameterizedTest
    @ValueSource(ints = [0, 1, 2, 3, 4])
    fun `login relocation loads the lobby map regardless of saved location`(location: Int) {
        TestCycle().use { test ->
            val savedCoords =
                when (location) {
                    0 -> lobby.translateX(2)
                    1 -> CoordGrid(3222, 3218, 0)
                    2 -> CoordGrid(3208, 3220, 2)
                    3 -> RegionRegistry.workingAreaSmall.calculateCoord(0)
                    else -> RegionRegistry.workingAreaLarge.calculateCoord(0)
                }
            // SessionStart initializes networking before content login hooks relocate players.
            test.init(savedCoords)
            val login = assertInstanceOf(RebuildLogin::class.java, test.packets.single())
            assertEquals(savedCoords.x shr 3, login.zoneX)
            assertEquals(savedCoords.z shr 3, login.zoneZ)

            test.telejump(lobby)
            test.update()

            val loadedMap = test.packets.filterIsInstance<StaticRebuildMessage>().last()
            assertEquals(lobby.x shr 3, loadedMap.zoneX, "Client must load the lobby terrain")
            assertEquals(lobby.z shr 3, loadedMap.zoneZ, "Client must load the lobby scenery")
            assertEquals(if (location == 0) 1 else 2, test.packets.size)

            // Repeated updates and lobby teleports must not continually rebuild the same map.
            val packetCount = test.packets.size
            test.update()
            test.telejump(lobby)
            test.update()
            assertEquals(packetCount, test.packets.size)
        }
    }

    @Test
    fun `login within an instance sends its template map on the first update`() {
        TestCycle().use { test ->
            val registered =
                assertInstanceOf(
                    RegionRegistryResult.Add.Success::class.java,
                    test.regions.registerSmall(),
                )
            val coords = registered.region.southWest.translate(48, 48)
            test.init(coords)
            test.update()

            val rebuild = assertInstanceOf(RebuildRegion::class.java, test.packets.last())
            assertEquals(coords.x shr 3, rebuild.zoneX)
            assertEquals(coords.z shr 3, rebuild.zoneZ)
            assertEquals(2, test.packets.size)
            test.update()
            assertEquals(2, test.packets.size)
        }
    }

    @Test
    fun `teleports between the lobby and a raid rebuild the map after login`() {
        TestCycle().use { test ->
            test.init(lobby)
            test.update()
            assertEquals(1, test.packets.size)

            val registered =
                assertInstanceOf(
                    RegionRegistryResult.Add.Success::class.java,
                    test.regions.registerSmall(),
                )
            test.telejump(registered.region.southWest.translate(48, 48))
            test.update()
            assertInstanceOf(RebuildRegion::class.java, test.packets.last())

            test.telejump(lobby)
            test.update()
            val rebuild = assertInstanceOf(RebuildNormal::class.java, test.packets.last())
            assertEquals(lobby.x shr 3, rebuild.zoneX)
            assertEquals(lobby.z shr 3, rebuild.zoneZ)
        }
    }

    private class TestCycle : AutoCloseable {
        private val protocols = NpcInfoTestFactory.create()
        private val playerInfo = protocols.playerInfoProtocol.alloc(1, OldSchoolClientType.DESKTOP)
        private val npcInfo = protocols.npcInfoProtocol.alloc(1, OldSchoolClientType.DESKTOP)
        private val collision = collisionFactory.borrowSharedMap()
        private val locTypes = locTypeListFactory.createDefault()
        private val locZones = LocZoneStorage()
        private val locs = locRegistryFactory.createNormal(collision, locZones)
        val regions = regionRegistryFactory.create(collision, locs, locTypes, locZones)
        val packets = mutableListOf<OutgoingGameMessage>()
        private val xtea =
            object : XteaProvider {
                override fun provide(mapsquareId: Int): XteaKey = XteaKey.ZERO
            }
        private val cycle =
            RspCycle(
                { packets.add(it) },
                playerInfo,
                npcInfo,
                xtea,
                ObjTypeList(mutableMapOf()),
                regions,
            )
        private val player = Player().apply { appearance.clearRebuildFlag() }

        fun init(coords: CoordGrid) {
            player.coords = coords
            cycle.init(player)
        }

        fun telejump(coords: CoordGrid) {
            collision.allocateIfAbsent(coords.x, coords.z, coords.level)
            PathingEntityCommon.telejump(player, collision, coords)
        }

        fun update() {
            PlayerRegionProcessor(regions).process(player)
            PlayerBuildAreaProcessor().process(player)
            cycle.update(player)
        }

        override fun close() {
            packets.forEach { it.safeRelease() }
            protocols.playerInfoProtocol.dealloc(playerInfo)
            protocols.npcInfoProtocol.dealloc(npcInfo)
        }
    }
}
