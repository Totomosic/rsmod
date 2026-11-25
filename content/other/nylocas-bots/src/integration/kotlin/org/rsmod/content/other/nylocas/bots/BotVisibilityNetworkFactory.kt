package org.rsmod.content.other.nylocas.bots

import io.netty.buffer.Unpooled
import java.math.BigInteger
import net.rsprot.compression.HuffmanCodec
import net.rsprot.compression.provider.DefaultHuffmanCodecProvider
import net.rsprot.crypto.rsa.RsaKeyPair
import net.rsprot.crypto.xtea.XteaKey
import net.rsprot.protocol.api.AbstractNetworkServiceFactory
import net.rsprot.protocol.api.GameConnectionHandler
import net.rsprot.protocol.api.js5.Js5GroupProvider
import net.rsprot.protocol.api.login.GameLoginResponseHandler
import net.rsprot.protocol.common.client.OldSchoolClientType
import net.rsprot.protocol.loginprot.incoming.util.AuthenticationType
import net.rsprot.protocol.loginprot.incoming.util.LoginBlock
import net.rsprot.protocol.message.codec.incoming.GameMessageConsumerRepository
import net.rsprot.protocol.message.codec.incoming.provider.GameMessageConsumerRepositoryProvider
import org.rsmod.game.entity.Player

/** Creates the real info protocols without starting listeners or accepting connections. */
@OptIn(ExperimentalUnsignedTypes::class)
internal class BotVisibilityNetworkFactory : AbstractNetworkServiceFactory<Player>() {
    override val ports = emptyList<Int>()
    override val supportedClientTypes = listOf(OldSchoolClientType.DESKTOP)

    override fun getRsaKeyPair() = RsaKeyPair(BigInteger.ONE, BigInteger.TEN)

    override fun getHuffmanCodecProvider(): DefaultHuffmanCodecProvider {
        val bytes = Unpooled.wrappedBuffer(ByteArray(256) { 8 })
        return try {
            DefaultHuffmanCodecProvider(HuffmanCodec.create(bytes))
        } finally {
            bytes.release()
        }
    }

    override fun getJs5GroupProvider() = Js5GroupProvider { _, _ -> error("No JS5 connections") }

    override fun getGameMessageConsumerRepositoryProvider() =
        GameMessageConsumerRepositoryProvider<Player> {
            GameMessageConsumerRepository(emptyMap(), emptyList())
        }

    override fun getGameConnectionHandler() =
        object : GameConnectionHandler<Player> {
            override fun onLogin(
                responseHandler: GameLoginResponseHandler<Player>,
                block: LoginBlock<AuthenticationType>,
            ) = error("No login connections")

            override fun onReconnect(
                responseHandler: GameLoginResponseHandler<Player>,
                block: LoginBlock<XteaKey>,
            ) = error("No reconnect connections")
        }
}
