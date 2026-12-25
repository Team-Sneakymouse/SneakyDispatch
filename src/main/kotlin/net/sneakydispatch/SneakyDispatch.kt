package net.sneakydispatch

import com.sneakyvariables.api.Scope
import com.sneakyvariables.api.SneakyVariables
import com.sneakyvariables.api.VariableDefinition
import net.sneakydispatch.commands.*
import net.sneakydispatch.dispatch.DispatchManager
import net.sneakydispatch.dispatch.DutyTracker
import net.sneakydispatch.dispatch.EmergencyInventoryListener
import net.sneakydispatch.dispatch.UnitManager
import net.sneakydispatch.dispatch.UnitManagerListener
import net.sneakydispatch.dispatch.registerDutyListeners
import net.sneakydispatch.emergency.EmergencyManager
import org.bukkit.Bukkit
import org.bukkit.permissions.Permission
import org.bukkit.plugin.java.JavaPlugin
import java.io.File
import kotlin.random.Random

/**
 * Main class for the SneakyDispatch plugin.
 * Manages initialization, configuration loading, and event registration.
 */
class SneakyDispatch : JavaPlugin() {

    /** Manages emergency-related logic. */
    lateinit var emergencyManager: EmergencyManager

    /** Manages the dispatch system and related tasks. */
    lateinit var dispatchManager: DispatchManager

    /** Manages units of paladins. */
    lateinit var unitManager: UnitManager

    /** Fires DutyChangedEvent when a player's public duty changes. */
    lateinit var dutyTracker: DutyTracker

    /** Flag indicating if PlaceholderAPI (PAPI) is active. */
    var papiActive: Boolean = false

    // Upper and lower bounds for the cooldown randomizers
    private var encounterCooldownLowerBoundMillis = 0L
    private var encounterCooldownUpperBoundMillis = 0L
    private var idleTimeLowerBoundMillis = 0L
    private var idleTimeUpperBoundMillis = 0L

    /**
     * Called when the plugin is enabled. Initializes managers, registers commands,
     * and sets up event listeners and permissions.
     */
    override fun onEnable() {
        // Save the default configuration file if it doesn't exist.
        saveDefaultConfig()

        // Parse the configs that need to be parsed on enable
        // Encounter cooldown randomizer range
        val encounterCooldownString = config.getString("encounter-cooldown") ?: "15-30"
        val encounterCooldownParts = encounterCooldownString.split("-").mapNotNull { it.toIntOrNull() }

        encounterCooldownLowerBoundMillis = (encounterCooldownParts.getOrNull(0) ?: 15) * 60000L
        encounterCooldownUpperBoundMillis =
            (encounterCooldownParts.getOrNull(1)?.times(60000L)) ?: encounterCooldownLowerBoundMillis

        // Encounter cooldown randomizer range
        val idleTimeString = config.getString("paladin-idle-time") ?: "10-20"
        val idleTimeParts = idleTimeString.split("-").mapNotNull { it.toIntOrNull() }

        idleTimeLowerBoundMillis = (idleTimeParts.getOrNull(0) ?: 15) * 60000L
        idleTimeUpperBoundMillis = (idleTimeParts.getOrNull(1)?.times(60000L)) ?: idleTimeLowerBoundMillis

        defineVariables()

        // Initialize the managers.
        emergencyManager = EmergencyManager()
        dispatchManager = DispatchManager()
        unitManager = UnitManager()
        dutyTracker = DutyTracker()

        // Register commands.
        server.commandMap.register(IDENTIFIER, CommandReportEmergency())
        server.commandMap.register(IDENTIFIER, CommandDispatch())
        server.commandMap.register(IDENTIFIER, CommandFreezeDispatch())
        server.commandMap.register(IDENTIFIER, CommandOnDuty())
        server.commandMap.register(IDENTIFIER, CommandOffDuty())
        server.commandMap.register(IDENTIFIER, CommandSquire())
        server.commandMap.register(IDENTIFIER, CommandDispatchPriority())
        server.commandMap.register(IDENTIFIER, CommandSquireRespond())

        // Register event listeners.
        server.pluginManager.registerEvents(EmergencyInventoryListener(), this)
        server.pluginManager.registerEvents(UnitManagerListener(), this)
        server.pluginManager.registerEvents(net.sneakydispatch.squire.SquireHitListener(), this)
        registerDutyListeners(this, dutyTracker)
        val bedtime = net.sneakydispatch.cards.BeforeBedtime(this)
        server.scheduler.runTaskTimer(this, Runnable { bedtime.tick() }, 100L, 20L)

        // Add permissions for the plugin.
        server.pluginManager.addPermission(Permission("$IDENTIFIER.*"))
        server.pluginManager.addPermission(Permission("$IDENTIFIER.command.*"))
        server.pluginManager.addPermission(Permission(PERMISSION_NEVERAVAILABLE))
        server.pluginManager.addPermission(Permission(PERMISSION_ONDUTY_OTHERS))

        // Check if PlaceholderAPI is available and activate if present.
        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            papiActive = true
            Placeholders().register()
        }

        // Players already online (a plugin reload) are tracked silently: no event storm.
        dutyTracker.start()
    }

    override fun onDisable() {
        if (::dutyTracker.isInitialized) dutyTracker.stop()
        if (SneakyVariables.isAvailable()) SneakyVariables.api().undefineAll(this)
    }

    /**
     * The character variables this plugin owns: `paladin` (1 on a paladin character) and `badge_number` (0-999, shown
     * by [net.sneakydispatch.dispatch.BadgePrefix]). Same scope and kind as the stored values and as any other
     * definer (MagicSpells YAML, until it drops them), so the definitions can overlap.
     */
    private fun defineVariables() {
        val variables = SneakyVariables.api()
        variables.undefineAll(this)
        variables.define(this, VariableDefinition.number("paladin", Scope.CHARACTER).min(0.0).max(1.0).build())
        variables.define(this, VariableDefinition.number("badge_number", Scope.CHARACTER).min(0.0).max(999.0).build())
    }

    /**
     * Called when the plugin is loaded.
     * Initializes the static instance of the plugin.
     */
    override fun onLoad() {
        instance = this
    }

    companion object {
        /** The unique identifier for the plugin. */
        const val IDENTIFIER = "sneakydispatch"

        /** The author(s) of the plugin. */
        const val AUTHORS = "Team Sneakymouse"

        /** The version of the plugin. */
        const val VERSION = "1.0.0"

        /** The running instance of the plugin. */
        private lateinit var instance: SneakyDispatch

		/** Permission nodes */	
		const val PERMISSION_NEVERAVAILABLE = "$IDENTIFIER.neveravailable"
		const val PERMISSION_ONDUTY_OTHERS = "$IDENTIFIER.command.onduty.others"

        /**
         * Logs a message using the plugin logger.
         * @param msg The message to log.
         */
        fun log(msg: String) {
            instance.logger.info(msg)
        }

        /**
         * Retrieves the plugin data folder.
         * @return The data folder as a [File].
         * @throws IllegalStateException if the data folder is null.
         */
        private fun getDataFolder(): File {
            return instance.dataFolder
        }

        /**
         * Retrieves the plugin's configuration file.
         * @return The configuration file as a [File].
         */
        fun getConfigFile(): File {
            return File(getDataFolder(), "config.yml")
        }

        /**
         * Checks if PlaceholderAPI (PAPI) is active.
         * @return `true` if PlaceholderAPI is active, `false` otherwise.
         */
        fun isPapiActive(): Boolean {
            return instance.papiActive
        }

        /**
         * Retrieves the running instance of the plugin.
         * @return The [SneakyDispatch] instance.
         */
        fun getInstance(): SneakyDispatch {
            return instance
        }

        /**
         * Retrieves the emergency manager instance.
         * @return The [EmergencyManager] instance.
         */
        fun getEmergencyManager(): EmergencyManager {
            return instance.emergencyManager
        }

        /**
         * Retrieves the dispatch manager instance.
         * @return The [DispatchManager] instance.
         */
        fun getDispatchManager(): DispatchManager {
            return instance.dispatchManager
        }

        /**
         * Retrieves the unit manager instance.
         * @return The [UnitManager] instance.
         */
        fun getUnitManager(): UnitManager {
            return instance.unitManager
        }

        /** The duty tracker (DutyChangedEvent). */
        fun getDutyTracker(): DutyTracker {
            return instance.dutyTracker
        }

        /**
         * Generates a random amount of milliseconds between the lower and upper bound of the encounter-cooldown config.
         * If both bounds are equal, returns the lower bound directly to avoid exceptions.
         *
         * @return The generated millisecond value.
         */
        fun getEncounterCooldown(): Long {
            return if (instance.encounterCooldownLowerBoundMillis == instance.encounterCooldownUpperBoundMillis) {
                instance.encounterCooldownLowerBoundMillis
            } else {
                Random.nextDouble(
                    instance.encounterCooldownLowerBoundMillis.toDouble(),
                    instance.encounterCooldownUpperBoundMillis.toDouble()
                ).toLong()
            }
        }

        /**
         * Generates a random amount of milliseconds between the lower and upper bound of the encounter-cooldown config.
         * If both bounds are 0, returns 0 to avoid exceptions.
         *
         * @return The generated millisecond value.
         */
        fun getIdleTime(): Long {
            return if (instance.idleTimeLowerBoundMillis == instance.idleTimeUpperBoundMillis) {
                instance.idleTimeLowerBoundMillis
            } else {
                Random.nextDouble(
                    instance.idleTimeLowerBoundMillis.toDouble(),
                    instance.idleTimeUpperBoundMillis.toDouble()
                ).toLong()
            }
        }
    }
}