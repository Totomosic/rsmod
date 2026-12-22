package org.rsmod.api.combat.player

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode
import org.rsmod.api.combat.commons.styles.AttackStyle
import org.rsmod.api.config.refs.objs
import org.rsmod.api.player.righthand
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.inv.InvObj

@Execution(ExecutionMode.SAME_THREAD)
class WeaponAttackRangeTest {
    @Test
    fun GameTestState.`black chinchompas reach nine tiles and ten on longrange`() = runGameTest {
        player.righthand = InvObj(objs.black_chinchompa)
        player.withProtectedAccess {
            assertEquals(9, weaponAttackRange(AttackStyle.AccurateRanged))
            assertEquals(9, weaponAttackRange(AttackStyle.RapidRanged))
            assertEquals(10, weaponAttackRange(AttackStyle.LongrangeRanged))
        }
    }

    @Test
    fun GameTestState.`Eye of ayak attacks from six tiles on accurate`() = runGameTest {
        val eye = findObjType { it.internalName == "eye_of_ayak" }.single()
        player.righthand = InvObj(eye)
        player.withProtectedAccess { assertEquals(6, weaponAttackRange(AttackStyle.AccurateMagic)) }
    }

    @Test
    fun GameTestState.`Eye of ayak attacks from eight tiles on longrange`() = runGameTest {
        val eye = findObjType { it.internalName == "eye_of_ayak" }.single()
        player.righthand = InvObj(eye)
        player.withProtectedAccess {
            assertEquals(8, weaponAttackRange(AttackStyle.LongrangeMagic))
        }
    }

    @Test
    fun GameTestState.`both tome forms reach seven tiles on accurate and nine on longrange`() =
        runGameTest {
            for (name in listOf("zoryas_tome", "zoryas_tome_uncharged")) {
                val tome = findObjType { it.internalName == name }.single()
                player.righthand = InvObj(tome)
                player.withProtectedAccess {
                    val accurate = attackRange(AttackStyle.AccurateMagic)
                    val longrange = attackRange(AttackStyle.LongrangeMagic)
                    assertEquals(7, accurate)
                    assertEquals(9, longrange)
                    assertTrue(isWithinDistance(coords.translateZ(7), accurate))
                    assertFalse(isWithinDistance(coords.translateZ(8), accurate))
                    assertTrue(isWithinDistance(coords.translateZ(9), longrange))
                    assertFalse(isWithinDistance(coords.translateZ(10), longrange))
                }
            }
        }

    @Test
    fun GameTestState.`ranged longrange and unarmed ranges retain their existing behavior`() =
        runGameTest {
            player.righthand = InvObj(objs.toxic_blowpipe)
            player.withProtectedAccess {
                assertEquals(5, weaponAttackRange(AttackStyle.AccurateRanged))
                assertEquals(7, weaponAttackRange(AttackStyle.LongrangeRanged))
            }
            player.righthand = null
            player.withProtectedAccess {
                assertEquals(1, weaponAttackRange(AttackStyle.AccurateMelee))
            }
        }
}
