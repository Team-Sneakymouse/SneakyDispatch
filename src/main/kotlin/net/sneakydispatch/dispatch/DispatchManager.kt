package net.sneakydispatch.dispatch

import net.sneakydispatch.cards.CardBonus
import org.bukkit.Bukkit
import net.sneakydispatch.SneakyDispatch
import net.sneakydispatch.emergency.Emergency
import net.sneakydispatch.squire.SquireBadge
import org.bukkit.entity.Player

/**
 * Manages emergency situations and dispatching players (paladins) to address emergencies.
 * This class is responsible for handling the reporting of emergencies, dispatching players,
 * and cleaning up expired emergencies.
 */
class DispatchManager {

    /** A map of ongoing emergencies, keyed by their UUID. */
    private val emergencies: MutableMap<String, Emergency> = mutableMapOf()

    /** The timestamp of the last encounter (in milliseconds). */
    var nextEncounterTime: Long = System.currentTimeMillis() + SneakyDispatch.getEncounterCooldown()

    /** The timestamp until which dispatching is frozen (in milliseconds). */
    var dispatchFrozenUntil: Long = 0

    /**
     * Reports a new emergency, adding it to the emergencies map and notifying the assigned paladins.
     *
     * @param emergency The emergency to report.
     */
    fun report(emergency: Emergency) {
        cleanup()

        /*val maxDistSq = SneakyDispatch.getInstance().config.getInt("emergency-radius", 50).toDouble().pow(2).toInt()

        // Prevent reporting emergencies that are too close to each other.
        for (em in emergencies.values) {
            if (emergency.location.distanceSquared(em.location) <= maxDistSq) return
        }*/

        emergencies[emergency.uuid] = emergency

        // Assign paladins to the emergency
        for (unit in SneakyDispatch.getUnitManager().getAvailableUnitsOrdered()) {
            if (unit.players.size <= emergency.getDispatchCap() - emergency.paladins.size + if (emergency.paladins.isNotEmpty()) 0 else 1) {
                emergency.assignPaladins(unit.players)
            }
        }

        // Notify the assigned paladins who are on a paladin character.
        val units = SneakyDispatch.getUnitManager()
        for (player in emergency.paladins) units.setNextDispatchTime(player)

        // Fury's Little List (a Duel Disk bonus): on-duty paladins who have it hear it, everyone else 10 seconds later.
        val early = units.getOnDutyPaladins().filter { it.isOnline && CardBonus.on(it, FURY) }.toSet()
        if (early.isEmpty()) return tell(emergency, emergency.paladins)
        emergency.publicAt = System.currentTimeMillis() + EARLY_TICKS * 50
        tell(emergency, early, squires = false)
        Bukkit.getScheduler().runTaskLater(SneakyDispatch.getInstance(), Runnable {
            tell(emergency, emergency.paladins.filter { it !in early })
            // who took it before the others knew of it: they hear that now
            for (pl in emergency.earlyResponders) others(emergency, pl) { it !in early }
        }, EARLY_TICKS)
    }

    /** Tells [players] who are on duty as paladins about a new emergency, and the [squires]. */
    private fun tell(emergency: Emergency, players: Collection<Player>, squires: Boolean = true) {
        val units = SneakyDispatch.getUnitManager()
        val vars = DispatchEffects.vars(emergency)
        for (player in players) {
            if (!player.isOnline || !units.isPaladinOnDuty(player)) continue
            DispatchEffects.play(DispatchEffects.EMERGENCY_REPORTED, player, vars, emergency)
        }

        // Paladin Squire Badge holders hear about it too (licenses/LICENSES.md #8).
        if (squires) SquireBadge.reported(emergency)
    }

    /** Whether [viewer]'s list shows it yet: for ten seconds only those with Fury's Little List see it. */
    fun shows(emergency: Emergency, viewer: Player): Boolean =
        System.currentTimeMillis() >= emergency.publicAt || CardBonus.on(viewer, FURY) && SneakyDispatch.getUnitManager().isPaladinOnDuty(viewer)

    companion object {
        const val FURY = "fury-s-little-list"
        const val EARLY_TICKS = 200L
    }

    /**
     * Retrieves a collection of ongoing emergencies.
     *
     * @return A mutable collection of [Emergency] objects representing ongoing emergencies.
     */
    fun getEmergencies(): MutableCollection<Emergency> {
        return emergencies.values
    }

    /**
     * Cleans up expired emergencies, removing them from the map. If an emergency expires
     * and its dispatch par (recommended responders) has not been fulfilled, an encounter
     * cooldown is triggered.
     */
    fun cleanup() {
        val iterator = emergencies.entries.iterator()

        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.value.isExpired()) {
                if (!entry.value.isParFulfilled()) {
                    nextEncounterTime = System.currentTimeMillis() + SneakyDispatch.getEncounterCooldown()
                }
                iterator.remove()
            }
        }
    }

    /**
     * Dispatches a paladin (player) to an ongoing emergency. The player being dispatched will receive
     * a self-dispatch command, while other paladins will receive a notification about the dispatch.
     * Picking the same emergency again only points the player there again: they count once and the others hear it once.
     *
     * @param uuid The UUID of the emergency.
     * @param pl The player (paladin) to dispatch.
     */
    fun dispatch(uuid: String, pl: Player) {
        val emergency = emergencies[uuid] ?: return

        val firstTime = emergency.addResponder(pl)

        // The dispatched paladin is sent there; the other paladins on a paladin character hear about it.
        val units = SneakyDispatch.getUnitManager()
        if (pl in units.getPaladins() && pl.isOnline && units.isPaladinOnDuty(pl)) DispatchEffects.play(DispatchEffects.DISPATCHED_SELF, pl, DispatchEffects.vars(emergency), emergency)
        if (!firstTime) return
        if (System.currentTimeMillis() < emergency.publicAt) emergency.earlyResponders += pl
        others(emergency, pl) { shows(emergency, it) }
    }

    /** Tells the other paladins on duty for whom [hears] is true that [pl] is on the way. */
    private fun others(emergency: Emergency, pl: Player, hears: (Player) -> Boolean) {
        val units = SneakyDispatch.getUnitManager()
        val vars = DispatchEffects.vars(emergency) + ("paladin" to Emergency.formatPaladinDisplayName(pl))
        for (player in units.getPaladins())
            if (player != pl && player.isOnline && units.isPaladinOnDuty(player) && hears(player)) DispatchEffects.play(DispatchEffects.DISPATCHED_OTHER, player, vars, emergency)
    }

    /**
     * Calculates the number of open dispatch slots across all ongoing emergencies.
     *
     * @return The total number of open dispatch slots.
     */
    private fun getOpenDispatchSlots(): Int {
        cleanup()

        var openSlots = 0

        for (emergency in getEmergencies()) {
            openSlots += (emergency.getDispatchCap() - emergency.dispatched).coerceAtLeast(0)
        }

        return openSlots
    }
}