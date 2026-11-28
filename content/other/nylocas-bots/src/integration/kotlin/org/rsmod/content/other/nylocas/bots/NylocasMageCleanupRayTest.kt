package org.rsmod.content.other.nylocas.bots

import jakarta.inject.Inject
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.rsmod.api.route.RayCastValidator
import org.rsmod.api.route.StepFactory
import org.rsmod.api.testing.GameTestState
import org.rsmod.content.areas.dungeons.nylocas.NylocasRoom
import org.rsmod.map.CoordGrid
import org.rsmod.map.square.MapSquareKey

/** Native-map rays used to check proposed Eye casts against encounter geometry. */
class NylocasMageCleanupRayTest {
    class Dependencies @Inject constructor(val rays: RayCastValidator, val steps: StepFactory)

    @ParameterizedTest
    @CsvSource("4248", "4249")
    fun `east barrier stops a player one tile before the lane`(row: Int, state: GameTestState) =
        state.runInjectedGameTest(Dependencies::class) { deps ->
            copyMapLocs(state, MapSquareKey.from(NylocasRoom.arena), level = 0)
            val room = createRegion(NylocasRoom.template)
            val inside = room.normal[CoordGrid(3301, row)]
            val lane = room.normal[CoordGrid(3302, row)]
            assertEquals(false, deps.steps.validated(inside, lane) == lane)
        }

    @ParameterizedTest
    @CsvSource(
        "3300,4249,3310,4249,true",
        "3300,4249,3310,4248,true",
        "3298,4247,3295,4238,false",
        "3300,4248,3310,4249,true",
        "3300,4248,3310,4248,true",
        "3298,4246,3295,4238,false",
    )
    fun `wave eleven casting rays on the packed map`(
        x: Int,
        y: Int,
        targetX: Int,
        targetY: Int,
        visible: Boolean,
        state: GameTestState,
    ) =
        state.runInjectedGameTest(Dependencies::class) { deps ->
            copyMapLocs(state, MapSquareKey.from(NylocasRoom.arena), level = 0)
            val room = createRegion(NylocasRoom.template)
            val source = room.normal[CoordGrid(x, y)]
            val target = room.normal[CoordGrid(targetX, targetY)]
            assertEquals(visible, deps.rays.hasLineOfSight(source, target))
        }

    @ParameterizedTest
    @CsvSource(
        "3295,4251,3292,4253,1", // control seed215613141308293 at270
        "3295,4251,3299,4244,1",
        "3296,4247,3292,4244,1", // combined seed191996532081100 at272
        "3295,4250,3292,4244,1", // combined seed191996532081086 at287
        "3295,4250,3300,4245,1",
        "3296,4246,3290,4248,1", // wave 10, seed 191996532081087 at tick 68
        "3296,4246,3291,4249,1",
        "3291,4250,3290,4250,1", // wave 10, seed 144638338297708 at tick 70
        "3295,4248,3304,4248,2", // East 18 at age five from two proposed staging positions
        "3296,4248,3304,4248,2",
        "3295,4248,3291,4252,1", // otherwise-idle support during wave 17
        "3295,4248,3297,4245,1",
        "3290,4249,3281,4248,2", // West 8 entrance from the staging tile
        "3290,4246,3292,4244,1", // Mage at 250, seed 68409655670024
        "3293,4248,3298,4244,1", // Ranger at 247, seed 68409655670027
        "3296,4244,3301,4248,2", // East 27 parent at 264, seed 68409655670026
    )
    fun `mage has line of sight to the observed footprint`(
        sourceX: Int,
        sourceZ: Int,
        targetX: Int,
        targetZ: Int,
        size: Int,
        state: GameTestState,
    ) =
        state.runInjectedGameTest(Dependencies::class) { deps ->
            val room = createRegion(NylocasRoom.template)
            val source = room.normal[CoordGrid(sourceX, sourceZ)]
            val target = room.normal[CoordGrid(targetX, targetZ)]
            assertEquals(true, deps.rays.hasLineOfSight(source, target, destWidth = size, destLength = size))
        }
}
