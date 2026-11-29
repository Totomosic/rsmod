package org.rsmod.content.other.login

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import jakarta.inject.Inject
import org.junit.jupiter.api.Test
import org.rsmod.api.registry.player.PlayerRegistry
import org.rsmod.api.testing.GameTestState
import org.rsmod.game.entity.Player
import org.slf4j.LoggerFactory

class SessionLoggingTest {
    class Dependencies @Inject constructor(val registry: PlayerRegistry)

    @Test
    fun GameTestState.`session logs include the count after each registration and removal`() =
        runInjectedGameTest(Dependencies::class, null, LoginScript::class) { deps ->
            player.displayName = "SessionLogMain"
            val logger = LoggerFactory.getLogger(LoginScript::class.java) as Logger
            val appender = ListAppender<ILoggingEvent>()
            appender.start()
            logger.addAppender(appender)
            try {
                val partner =
                    registerPlayer(
                        player = Player().apply { displayName = "SessionLogPartner" },
                        coords = player.coords,
                    )
                deps.registry.del(partner)
                deps.registry.del(player)
                assertEquals(
                    listOf(
                        "Player ${partner.displayName} logged in. Players online 2.",
                        "Player ${partner.displayName} logged out. Players online 1.",
                        "Player ${player.displayName} logged out. Players online 0.",
                    ),
                    appender.list
                        .map { it.formattedMessage }
                        .filter { it.startsWith("Player SessionLog") },
                )
            } finally {
                logger.detachAppender(appender)
                appender.stop()
            }
        }
}
