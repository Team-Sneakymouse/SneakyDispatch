package net.sneakydispatch.emergency

import me.clip.placeholderapi.PlaceholderAPI
import net.sneakydispatch.SneakyDispatch
import com.sneakyutils.util.TextUtility
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import java.util.*

/**
 * Manages emergency categories and their configurations. This class is responsible for
 * loading, storing, and accessing emergency categories defined in the configuration file.
 */
class EmergencyManager {

    /** A unique key used for identifying emergencies in persistent data. */
    val IDKEY: NamespacedKey = NamespacedKey(SneakyDispatch.getInstance(), "id")

    /** A map storing emergency categories, where keys are category names and values are [EmergencyCategory] objects. */
    private val emergencyCategories: MutableMap<String, EmergencyCategory> = mutableMapOf()

    /**
     * Loads emergency categories from the configuration file during the initialization of this manager.
     */
    init {
        loadEmergencyCategories()
    }

    /**
     * Loads emergency categories from the config.yml file. Clears existing categories before loading new ones.
     * If any error occurs during the loading process, an error message is logged, and categories are cleared.
     */
    private fun loadEmergencyCategories() {
        try {
            val configFile = SneakyDispatch.getConfigFile()
            if (!configFile.exists()) {
                throw IllegalStateException("config.yml not found")
            }

            val config = YamlConfiguration.loadConfiguration(configFile)
            val emergencySection = config.getConfigurationSection("emergencies") ?: return

            emergencyCategories.clear()

            // Iterate over emergency categories in the config and load them.
            emergencySection.getKeys(false).forEach { key ->
                val name = emergencySection.getString("$key.name") ?: key
                val description = emergencySection.getString("$key.description") ?: key
                val iconMaterialString = emergencySection.getString("$key.icon-material") ?: ""

                var iconMaterial = Material.matchMaterial(iconMaterialString)
                if (iconMaterial == null) {
                    SneakyDispatch.log(
                        "Invalid material '$iconMaterialString' specified for emergency '$key'. Using default."
                    )
                    iconMaterial = Material.MUSIC_DISC_CAT
                }

                val iconItemModel = parseItemModel(
                    emergencySection.getString("$key.icon-item-model"), "emergencies.$key.icon-item-model"
                )
                // Legacy fallback for unconverted configs; ignored when an item model is set.
                val iconCustomModelData = emergencySection.getInt("$key.icon-custom-model-data")
                val dispatchCap = emergencySection.getInt("$key.dispatch-cap")
                val dispatchPar = emergencySection.getInt("$key.dispatch-par")
                val durationMillis = emergencySection.getInt("$key.duration-millis")

                emergencyCategories[key] = EmergencyCategory(
                    name,
                    description,
                    iconMaterial,
                    iconItemModel,
                    iconCustomModelData,
                    if (dispatchCap > 0) dispatchCap else 1,
                    dispatchPar,
                    if (durationMillis > 0) durationMillis else 600000
                )
            }
        } catch (e: Exception) {
            SneakyDispatch.log("An error occurred while loading emergency categories: ${e.message}")
        }
    }

    /**
     * Retrieves a read-only map of emergency categories.
     * @return A map of emergency category keys to their corresponding [EmergencyCategory] objects.
     */
    fun getEmergencyCategories(): Map<String, EmergencyCategory> {
        return emergencyCategories
    }

    /**
     * Retrieves an emergency category by its key, performing a case-insensitive search if an
     * exact match is not found.
     * @param key The key of the emergency category to retrieve.
     * @return The [EmergencyCategory] if found, otherwise null.
     */
    fun getCategory(key: String): EmergencyCategory? {
        return emergencyCategories[key] ?: emergencyCategories.entries.find { it.key.equals(key, ignoreCase = true) }?.value
    }

    companion object {
        /**
         * Parses a configured item model id (e.g. `lom:icons/dispatch_misc`).
         * @return The [NamespacedKey], or null when unset, blank or invalid (no model is applied).
         */
        fun parseItemModel(configured: String?, path: String): NamespacedKey? {
            if (configured.isNullOrBlank()) return null
            val key = NamespacedKey.fromString(configured.trim())
            if (key == null) {
                SneakyDispatch.log("Invalid item model '$configured' at $path. Using no model.")
            }
            return key
        }
    }
}



/**
 * Represents an emergency category with its associated properties.
 *
 * @param name The name of the emergency category.
 * @param description The description of the emergency category.
 * @param iconMaterial The material used for the emergency's icon.
 * @param iconItemModel The item model for the icon, or null for the plain material.
 * @param iconCustomModelData Legacy integer custom model data for the icon; only used when [iconItemModel] is null (0 = none).
 * @param dispatchCap The maximum number of responders that can be dispatched to this emergency.
 * @param dispatchPar The recommended number of responders for this emergency.
 * @param durationMillis The duration of the emergency in milliseconds.
 */
data class EmergencyCategory(
    val name: String,
    val description: String,
    val iconMaterial: Material,
    val iconItemModel: NamespacedKey?,
    val iconCustomModelData: Int,
    val dispatchCap: Int,
    val dispatchPar: Int,
    val durationMillis: Int
) {
    /**
     * [iconItemModel] as a quoted MagicSpells cast argument (`"ns:key"`, or `""` for none). Quoted so an empty value
     * still occupies its argument slot instead of shifting the arguments after it.
     */
    val iconItemModelArg: String get() = "\"${iconItemModel?.toString() ?: ""}\""
}

/**
 * Represents an individual emergency associated with a player.
 *
 * @param category The category of the emergency.
 * @param player The player who reported the emergency.
 */
data class Emergency(val category: EmergencyCategory, val player: Player) {
    val uuid: String = UUID.randomUUID().toString()
    val location: Location = player.location

    /**
     * Location text resolved once at creation from the global `location-string` config.
     * Injected into descriptions via `[locationString]`.
     */
    val locationString: String = run {
        val template = SneakyDispatch.getInstance().config.getString("location-string")
            ?: "%sneakyplots_district_name%"
        if (SneakyDispatch.isPapiActive()) {
            PlaceholderAPI.setPlaceholders(player, template).replace("none", "Moonwell Pass")
        } else {
            template
        }
    }

    /** The description of the emergency, optionally with PlaceholderAPI replacements. */
    private var description: String = buildDescription(0)

    /** Delay before the emergency becomes active. */
    var delay: Long = 0
        set(value) {
            startTime -= delay - value
            field = value
            description = buildDescription(value)
        }

    /**
     * Builds the emergency description from the category template.
     * Applies delayed text replacements when [delayMillis] > 0, injects [locationString],
     * then runs PlaceholderAPI if enabled.
     */
    private fun buildDescription(delayMillis: Long): String {
        var desc = category.description

        if (delayMillis > 0) {
            val config = SneakyDispatch.getInstance().config
            val replacements = config.getConfigurationSection("delayed-tooltip-text-replacements")
            if (replacements != null) {
                for (key in replacements.getKeys(false)) {
                    val replacementList = replacements.getStringList(key)
                    if (replacementList.isNotEmpty()) {
                        val replacement = replacementList.random()
                        desc = desc.replace(key, replacement)
                    }
                }
            }
        }

        desc = desc.replace("[locationString]", locationString)

        return if (SneakyDispatch.isPapiActive()) {
            PlaceholderAPI.setPlaceholders(player, desc).replace("none", "Moonwell Pass")
        } else {
            desc
        }
    }

    /** The start time of the emergency. */
    private var startTime: Long = System.currentTimeMillis() + delay

    /** The players dispatched to handle this emergency, each once. */
    private val responders = mutableSetOf<UUID>()

    /** The number of players dispatched to handle this emergency. */
    val dispatched: Int get() = responders.size

    /** When everyone may know of it (epoch milliseconds; DispatchManager.shows). */
    var publicAt: Long = 0

    /** Who answered while only some could see it: the others hear of them when it goes public. */
    val earlyResponders = LinkedHashSet<Player>()

    /** The number of times that this particular emergency was reported. */
    var reportedAmount: Int = 1

    /** The paladins that this event was assigned to. */
    val paladins = mutableListOf<Player>()

    /** Pre-computed display names for assigned paladins, parsed once at assignment. */
    val paladinDisplayNames = mutableListOf<String>()

    /**
     * Assigns paladins to this emergency and caches their display names for the GUI lore.
     */
    fun assignPaladins(players: Collection<Player>) {
        for (player in players) {
            paladins.add(player)
            paladinDisplayNames.add(formatPaladinDisplayName(player))
        }
    }

    /** Whether [other] is in this emergency's world and within the squared distance [radiusSq] of it. */
    fun isNear(other: Location, radiusSq: Double): Boolean {
        return location.isWorldLoaded && location.world == other.world && location.distanceSquared(other) <= radiusSq
    }

    /** Checks if the emergency has expired based on its duration. */
    fun isExpired(): Boolean {
        return (System.currentTimeMillis() >= startTime + category.durationMillis)
    }

    /** Counts the player as a responder; false when they already are one. */
    fun addResponder(player: Player): Boolean {
        return responders.add(player.uniqueId)
    }

    /** Gets the maximum number of responders allowed for this emergency. */
    fun getDispatchCap(): Int {
        return category.dispatchCap
    }

    /** Checks if the dispatch cap has been fulfilled. */
    private fun isCapFulfilled(): Boolean {
        return (dispatched >= category.dispatchCap)
    }

    /** Checks if the dispatch par (recommended responders) has been fulfilled. */
    fun isParFulfilled(): Boolean {
        return (dispatched >= category.dispatchPar)
    }

    /** Retrieves the name of the emergency. */
    fun getName(): String {
        return category.name
    }

    /**
     * Generates an item representing the emergency, which includes custom metadata, lore,
     * and dispatch information.
     * @return The [ItemStack] representing the emergency.
     */
    fun getIconItem(): ItemStack {
        val itemStack: ItemStack
        val itemModel: NamespacedKey?
        val customModelData: Int
        val dispatchColorCode: String

        if (!isCapFulfilled()) {
            itemStack = ItemStack(category.iconMaterial)
            itemModel = category.iconItemModel
            customModelData = category.iconCustomModelData
            dispatchColorCode = "&3"
        } else {
            val iconMaterialString = SneakyDispatch.getInstance().config.getString("cap-icon-material") ?: "red_wool"
            var iconMaterial = Material.matchMaterial(iconMaterialString)
            if (iconMaterial == null) {
                SneakyDispatch.log(
                    "Invalid material '$iconMaterialString' specified for dispatch cap. Using default."
                )
                iconMaterial = Material.RED_WOOL
            }

            itemStack = ItemStack(iconMaterial)
            val config = SneakyDispatch.getInstance().config
            itemModel = EmergencyManager.parseItemModel(config.getString("cap-icon-item-model"), "cap-icon-item-model")
            customModelData = config.getInt("cap-icon-custom-model-data")
            dispatchColorCode = "&4"
        }

        val meta = itemStack.itemMeta

        // Set the icon look (item model; legacy integer custom model data only as fallback), display name, and lore.
        if (itemModel != null) {
            meta.setItemModel(itemModel)
        } else if (customModelData != 0) {
            val cmd = meta.customModelDataComponent
            cmd.setFloats(listOf(customModelData.toFloat()))
            meta.setCustomModelDataComponent(cmd)
        }
        meta.displayName(
            TextUtility.convertToComponent(
                "&a${if (delay > 0) "Local Report: " else ""}${category.name}"
            )
        )

        val lore = mutableListOf<String>()

        // Compute time since the emergency was reported (in minutes).
        val minutesSinceReport =
            ((System.currentTimeMillis() - startTime) / 60000).coerceAtLeast(0)

        // Split the description into lines of a maximum length
        val descriptionLines = TextUtility.splitIntoLines(description, 30)

        // Add each line of the description to the lore
        for (line in descriptionLines) {
            lore.add("&e$line")
        }

        // Add the dispatched information to the lore
        lore.add("")
        lore.add("&eReports: &3$reportedAmount")
        lore.add(
            "&eReported: &3$minutesSinceReport minute${if (minutesSinceReport == 1L) "" else "s"} ago"
        )
        lore.add("&eDispatched: ${dispatchColorCode}[ $dispatched / ${category.dispatchCap} ]")
        lore.add("")

        // Add the names of the priority players
        lore.add("&eAssigned to:")
        for (displayName in paladinDisplayNames) {
            lore.add("&3$displayName")
        }

        meta.lore(lore.map { TextUtility.convertToComponent(it) })

        // Set persistent data.
        val persistentData = meta.persistentDataContainer
        persistentData.set(
            SneakyDispatch.getEmergencyManager().IDKEY, PersistentDataType.STRING, uuid
        )

        itemStack.itemMeta = meta
        return itemStack
    }

	companion object {
		fun formatPaladinDisplayName(paladin: Player): String {
			val template = SneakyDispatch.getInstance().config.getString("paladin-name-display") ?: "[playerName]"
			val withName = template.replace("[playerName]", paladin.name)
			return if (SneakyDispatch.isPapiActive()) {
				PlaceholderAPI.setPlaceholders(paladin, withName)
			} else {
				withName
			}
		}
	}
}