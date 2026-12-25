package net.sneakydispatch.cards

import com.sneakycardgames.api.SneakyCardGamesApi
import org.bukkit.Bukkit
import org.bukkit.entity.Player

/** The Duel Disks' card bonuses (SneakyCardGames, optional), all per account. Without that plugin nothing is on. */
object CardBonus {

    private inline fun <T> ask(none: T, what: () -> T): T =
        if (!Bukkit.getPluginManager().isPluginEnabled("SneakyCardGames")) none else try {
            what()
        } catch (_: LinkageError) {
            none
        }

    fun on(p: Player, id: String): Boolean = ask(false) { SneakyCardGamesApi.bonusActive(p, id) }

    fun ready(p: Player, id: String, what: String, millis: Long): Boolean = ask(false) { SneakyCardGamesApi.bonusReady(p, id, what, millis) }

    fun gold(p: Player, id: String, gold: Long): Boolean = ask(false) { SneakyCardGamesApi.bonusGold(p, id, gold) }

    fun holders(id: String): List<Player> = ask(emptyList()) { SneakyCardGamesApi.bonusHolders(id) }
}
