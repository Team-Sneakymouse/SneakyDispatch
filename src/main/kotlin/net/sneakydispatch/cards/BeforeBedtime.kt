package net.sneakydispatch.cards

import com.sneakyutils.util.Waypoints
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.sneakydispatch.SneakyDispatch
import org.bukkit.Bukkit
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.SoundCategory
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.scheduler.BukkitTask
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Before Bedtime, a Duel Disk bonus: once a night a hotline rings for its holder. Three minutes to get to the trouble (an
 * open emergency, or a spot somewhere near) for 500 gold and a rainbow over it. A call ends when they leave or change
 * worlds; a night without an answer is a night without gold.
 */
class BeforeBedtime(private val plugin: SneakyDispatch) {

    private class Call(val at: Location, val until: Long)

    private val calls = HashMap<UUID, Call>()
    /** the night somebody's hotline rang last */
    private val rang = HashMap<UUID, Long>()

    /** Once a second. */
    fun tick() {
        val on = CardBonus.holders(BONUS)
        if (on.isEmpty()) return calls.clear()
        val here = on.map { it.uniqueId }.toSet()
        calls.keys.retainAll(here)
        for (p in on) {
            val call = calls[p.uniqueId]
            if (call != null) answer(p, call) else if (!p.isDead && night(p.world.time)) ring(p)
        }
    }

    private fun ring(p: Player) {
        val night = p.world.fullTime / 24_000
        if (rang[p.uniqueId] == night || Random.nextInt(60) > 0) return
        val at = trouble(p) ?: return
        if (!CardBonus.ready(p, BONUS, "call", ONCE)) return
        rang[p.uniqueId] = night
        calls[p.uniqueId] = Call(at, System.currentTimeMillis() + TIME)
        for (n in 0L..5L) Bukkit.getScheduler().runTaskLater(plugin, Runnable {
            if (p.isOnline) p.playSound(p.location, Sound.BLOCK_NOTE_BLOCK_BELL, SoundCategory.PLAYERS, 0.8f, if (n % 2 == 0L) 1.6f else 1.3f)
        }, n * 4 + 1)
        p.sendMessage(Component.text("The hotline rings in your pocket. ", NamedTextColor.LIGHT_PURPLE)
            .append(Component.text("Trouble! You have three minutes to get there before bedtime.", NamedTextColor.GRAY)))
        try {
            Waypoints.guide(p, at, "paladin")
        } catch (_: LinkageError) {
        }
    }

    private fun answer(p: Player, call: Call) {
        if (p.world != call.at.world || System.currentTimeMillis() > call.until) {
            calls.remove(p.uniqueId)
            p.sendMessage(Component.text("The hotline has gone quiet. Somebody else saved the day.", NamedTextColor.GRAY))
            return
        }
        if (!there(p.x - call.at.x, p.y - call.at.y, p.z - call.at.z)) return
        calls.remove(p.uniqueId)
        if (!CardBonus.gold(p, BONUS, GOLD)) return
        p.sendMessage(Component.text("The day is saved, and it's not even bedtime. $GOLD gold.", NamedTextColor.LIGHT_PURPLE))
        rainbow(call.at)
    }

    /** An emergency far enough to be a run, or a spot on the ground near enough for three minutes. */
    private fun trouble(p: Player): Location? {
        val from = p.location
        SneakyDispatch.getDispatchManager().getEmergencies().filter { !it.isExpired() && System.currentTimeMillis() >= it.publicAt }.map { it.location }
            .filter { it.world == p.world && it.distance(from) in 60.0..300.0 }.minByOrNull { it.distanceSquared(from) }?.let { return it }
        repeat(12) {
            val turn = Random.nextDouble(2 * PI)
            val far = Random.nextDouble(80.0, 150.0)
            val x = (from.x + cos(turn) * far).toInt()
            val z = (from.z + sin(turn) * far).toInt()
            if (!p.world.isChunkLoaded(x shr 4, z shr 4)) return@repeat
            val top = p.world.getHighestBlockAt(x, z)
            if (top.isSolid && top.y > p.world.minHeight && top.y - from.y in -40.0..40.0) return top.location.add(0.5, 1.0, 0.5)
        }
        return null
    }

    private fun rainbow(at: Location) {
        var times = 0
        lateinit var task: BukkitTask
        task = Bukkit.getScheduler().runTaskTimer(plugin, Runnable {
            if (++times > 20) return@Runnable task.cancel()
            val world: World = at.world ?: return@Runnable task.cancel()
            for ((band, colour) in COLOURS.withIndex()) {
                val dust = Particle.DustOptions(colour, 4f)
                val r = 26.0 - band * 0.9
                for (i in 0..44) {
                    val a = PI * i / 44
                    world.spawnParticle(Particle.DUST, at.x + cos(a) * r, at.y + sin(a) * r, at.z, 1, 0.0, 0.0, 0.0, 0.0, dust, true)
                }
            }
        }, 1L, 10L)
    }

    companion object {
        const val BONUS = "before-bedtime"
        const val GOLD = 500L
        const val TIME = 180_000L
        /** Shorter than a day of the world's clock, so a restart in the night brings no second call. */
        const val ONCE = 780_000L
        private val COLOURS = listOf(Color.RED, Color.ORANGE, Color.YELLOW, Color.LIME, Color.AQUA, Color.BLUE, Color.PURPLE)

        fun night(time: Long): Boolean = time in 13_000L..22_999L

        /** Whether somebody this far from the trouble is there: on another floor counts too. */
        fun there(x: Double, y: Double, z: Double): Boolean = x * x + z * z <= 64 && y in -12.0..12.0
    }
}
