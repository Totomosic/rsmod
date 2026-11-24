package org.rsmod.api.player.worn

import org.rsmod.api.config.refs.objs
import org.rsmod.game.inv.InvObj
import org.rsmod.game.inv.isAnyType
import org.rsmod.game.type.obj.ObjType

/** Blowpipes and Ascension crossbows have unlimited scales and dragon darts. */
public object Blowpipe {
    public const val CAPACITY: Int = 16_383

    public fun isLoaded(obj: InvObj?): Boolean =
        obj.isAnyType(
            objs.toxic_blowpipe,
            objs.toxic_blowpipe_uncharged,
            objs.blazing_blowpipe,
            objs.blazing_blowpipe_uncharged,
        )

    public fun scales(obj: InvObj?): Int = if (isLoaded(obj)) CAPACITY else 0

    public fun darts(obj: InvObj?): Int = if (isLoaded(obj)) CAPACITY else 0

    public fun dartType(obj: InvObj?): ObjType? = if (isLoaded(obj)) objs.dragon_dart else null
}
