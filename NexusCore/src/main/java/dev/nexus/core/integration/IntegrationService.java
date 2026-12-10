package dev.nexus.core.integration;

import dev.nexus.core.util.NexusLogger;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Detects optional third-party plugins and exposes safe wrappers around them.
 * <p>
 * NexusCore knows the plugins a Nexus server commonly runs (see {@link #KNOWN}). For each one it detects whether it
 * is installed, which version, whether that version is new enough, and whether the owner switched it off in
 * {@code integrations.yml} ({@code auto}, {@code true} or {@code false}). Nexus plugins call {@link #isActive(String)}
 * before touching another plugin's API and register their hooks only then; nothing is ever required.
 * Every method works (returning a neutral value) when the integration is missing or disabled in config.
 */
public final class IntegrationService {

    public static final String VAULT = "Vault";
    public static final String PLACEHOLDER_API = "PlaceholderAPI";
    public static final String LUCKPERMS = "LuckPerms";
    public static final String FLOODGATE = "floodgate";
    public static final String GEYSER = "Geyser-Spigot";

    /**
     * A plugin Nexus knows how to work with.
     *
     * @param name        key used in integrations.yml and {@link #isActive(String)}
     * @param pluginNames plugin names to look for, first match wins (e.g. Vault, VaultUnlocked)
     * @param minVersion  lowest supported version, empty for any
     * @param purpose     what Nexus uses it for (shown in /nexus integrations)
     */
    public record Known(String name, List<String> pluginNames, String minVersion, String purpose) {
    }

    /** Every plugin Nexus detects. Others can be added with {@link #register(Known)}. */
    public static final List<Known> KNOWN = List.of(
            new Known(VAULT, List.of("Vault", "VaultUnlocked"), "1.7", "economy provider bridge (NexusEconomy registers with it)"),
            new Known(PLACEHOLDER_API, List.of("PlaceholderAPI"), "2.11", "%nexus_...% placeholders, placeholders in messages"),
            new Known(LUCKPERMS, List.of("LuckPerms"), "5.4", "permission meta (limits), primary group"),
            new Known(FLOODGATE, List.of("floodgate", "NexusFloodgate"), "2.2", "Bedrock player detection and forms"),
            new Known(GEYSER, List.of("Geyser-Spigot", "NexusGeyser"), "2.0", "Bedrock support"),
            new Known("EssentialsX", List.of("Essentials"), "", "command conflicts handled; homes, warps, spawns, kits and balances import"),
            new Known("TAB", List.of("TAB"), "", "shows Nexus placeholders through PlaceholderAPI"),
            new Known("CoreProtect", List.of("CoreProtect"), "", "logs players' block changes itself; Nexus changes no blocks, so no hook is needed"),
            new Known("spark", List.of("spark"), "", "detected; no hook needed"),
            new Known("DiscordSRV", List.of("DiscordSRV"), "", "NexusDiscord sends through its bot, answers Discord commands, reads account links"),
            new Known("AuraSkills", List.of("AuraSkills"), "", "skills hand over to AuraSkills while it runs (NexusSkills)"),
            new Known("MythicMobs", List.of("MythicMobs"), "", "mob ids in quest KILL objectives, items (mythicmobs:Name) and MYTHIC_SKILL abilities"),
            new Known("MythicLib", List.of("MythicLib"), "", "detected; needed by MMOItems"),
            new Known("MMOItems", List.of("MMOItems"), "", "items by id (mmoitems:TYPE:ID) in rewards, recipes and /nitems give"),
            new Known("Skript", List.of("Skript"), "", "scripts can run Nexus commands and read %nexus_...% placeholders"),
            new Known("GriefPrevention", List.of("GriefPrevention"), "", "claims never overlap GriefPrevention claims; /claim import griefprevention"),
            new Known("WorldGuard", List.of("WorldGuard"), "7.0", "claims never overlap regions; pvp-deny regions are combat safe zones"),
            new Known("WorldEdit", List.of("WorldEdit", "FastAsyncWorldEdit"), "", "/claim selection claims the chunks of a WorldEdit selection"),
            new Known("Chunky", List.of("Chunky"), "", "detected; no hook needed"),
            new Known("JobsReborn", List.of("Jobs"), "", "jobs hand over to Jobs Reborn while it runs; /jobs import jobsreborn"),
            new Known("Shopkeepers", List.of("Shopkeepers"), "", "detected; no overlap with NexusShop"),
            new Known("AuctionHouse", List.of("AuctionHouse"), "", "detected; command conflicts handled"),
            new Known("ExcellentCrates", List.of("ExcellentCrates"), "", "runs next to NexusCrates: separate keys, /ncrate when it owns /crate"),
            new Known("ItemsAdder", List.of("ItemsAdder"), "", "items by id (itemsadder:ns:id) in rewards, recipes and /nitems give"),
            new Known("ModelEngine", List.of("ModelEngine"), "", "detected; models come from resource packs (item-model / custom-model-data)"),
            new Known("DeluxeMenus", List.of("DeluxeMenus"), "", "its menus can open Nexus menus and run Nexus commands"),
            new Known("Citizens", List.of("Citizens"), "", "quest NPCs: hand out and turn in quests, NPC objectives"),
            new Known("DecentHolograms", List.of("DecentHolograms"), "", "crate holograms are DecentHolograms holograms (holograms.provider)"),
            new Known("Quests", List.of("Quests"), "", "detected; command conflicts handled"),
            new Known("Multiverse-Core", List.of("Multiverse-Core"), "", "its worlds load before Nexus, so warps, homes and spawns in them work after restarts"),
            new Known("BlueMap", List.of("BlueMap"), "", "web map markers for warps, spawns and claims"));

    private final Server server;
    private final NexusLogger logger;
    private final Map<String, Known> known = new LinkedHashMap<>();
    private final Map<String, String> modes = new LinkedHashMap<>();
    private final Map<String, String> minOverrides = new LinkedHashMap<>();
    private final Map<String, IntegrationInfo> infos = new LinkedHashMap<>();

    public IntegrationService(Server server, NexusLogger logger) {
        this.server = server;
        this.logger = logger;
        KNOWN.forEach(k -> known.put(k.name(), k));
        known.keySet().forEach(name -> modes.put(name, "auto"));
    }

    /** Adds a plugin to detection (call before {@link #detect()}); a later Nexus plugin can register its own. */
    public synchronized void register(Known integration) {
        known.put(integration.name(), integration);
        modes.putIfAbsent(integration.name(), "auto");
    }

    /** Old-style switch: false turns an integration off, true sets it back to auto. */
    public synchronized void setAllowed(String name, boolean allowed) {
        modes.put(name, allowed ? "auto" : "false");
    }

    /**
     * Applies integrations.yml: {@code <name>: auto|true|false} or a section with {@code mode} and
     * {@code min-version}. {@code true} means the owner expects the plugin; a warning is logged when it is missing.
     */
    public synchronized void configure(ConfigurationSection section) {
        minOverrides.clear();
        if (section == null) {
            return;
        }
        for (String key : section.getKeys(false)) {
            String name = resolveName(key);
            if (name == null) {
                logger.warn("integrations.yml: unknown integration '" + key + "' (ignored)");
                continue;
            }
            String mode;
            if (section.isConfigurationSection(key)) {
                ConfigurationSection sub = section.getConfigurationSection(key);
                mode = String.valueOf(sub.get("mode", "auto"));
                String min = sub.getString("min-version", "");
                if (!min.isBlank()) {
                    minOverrides.put(name, min.strip());
                }
            } else {
                mode = String.valueOf(section.get(key));
            }
            mode = mode.toLowerCase(Locale.ROOT).strip();
            if (!mode.equals("auto") && !mode.equals("true") && !mode.equals("false")) {
                logger.warn("integrations.yml: " + key + " must be auto, true or false (was '" + mode + "'); using auto");
                mode = "auto";
            }
            modes.put(name, mode);
        }
    }

    private String resolveName(String key) {
        for (String name : known.keySet()) {
            if (name.equalsIgnoreCase(key)) {
                return name;
            }
        }
        return null;
    }

    /** Re-detects all integrations. */
    public synchronized void detect() {
        for (Known k : known.values()) {
            Plugin found = null;
            for (String pluginName : k.pluginNames()) {
                Plugin p = server.getPluginManager().getPlugin(pluginName);
                if (p != null) {
                    found = p;
                    break;
                }
            }
            String mode = modes.getOrDefault(k.name(), "auto");
            String min = minOverrides.getOrDefault(k.name(), k.minVersion());
            String version = found == null ? "" : found.getPluginMeta().getVersion();
            IntegrationInfo.State state;
            if (found == null || !found.isEnabled()) {
                state = IntegrationInfo.State.MISSING;
            } else if (mode.equals("false")) {
                state = IntegrationInfo.State.DISABLED;
            } else if (!min.isEmpty() && compareVersions(version, min) < 0) {
                state = IntegrationInfo.State.OUTDATED;
            } else {
                state = IntegrationInfo.State.ACTIVE;
            }
            IntegrationInfo info = new IntegrationInfo(k.name(), found == null ? k.pluginNames().getFirst() : found.getName(),
                    version, min, mode, state, k.purpose());
            IntegrationInfo before = infos.put(k.name(), info);
            if (before == null || before.state() != state) {
                switch (state) {
                    case ACTIVE -> logger.info("Integration enabled: " + k.name() + " " + version);
                    case OUTDATED -> logger.warn("Integration " + k.name() + " " + version + " is older than the supported "
                            + min + "; Nexus will not use it. Update it or set min-version in integrations.yml.");
                    case DISABLED -> logger.info("Integration " + k.name() + " is installed but switched off in integrations.yml.");
                    case MISSING -> {
                        if (mode.equals("true")) {
                            logger.warn("integrations.yml expects " + k.name() + " but it is not installed or failed to enable.");
                        } else if (before != null && before.state() == IntegrationInfo.State.ACTIVE) {
                            logger.info("Integration disabled: " + k.name());
                        }
                    }
                }
            }
        }
    }

    /**
     * Compares dotted versions numerically ("5.4.102" vs "5.4"); text after the numbers (e.g. "-SNAPSHOT", "+build")
     * is ignored. Missing parts count as 0.
     */
    public static int compareVersions(String a, String b) {
        int[] x = numbers(a);
        int[] y = numbers(b);
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int xi = i < x.length ? x[i] : 0;
            int yi = i < y.length ? y[i] : 0;
            if (xi != yi) {
                return Integer.compare(xi, yi);
            }
        }
        return 0;
    }

    private static int[] numbers(String version) {
        if (version == null) {
            return new int[0];
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\d+(?:\\.\\d+)*").matcher(version);
        if (!m.find()) {
            return new int[0];
        }
        String[] parts = m.group().split("\\.");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try {
                out[i] = Integer.parseInt(parts[i]);
            } catch (NumberFormatException e) {
                out[i] = Integer.MAX_VALUE;
            }
        }
        return out;
    }

    public synchronized boolean isActive(String name) {
        IntegrationInfo info = infos.get(name);
        return info != null && info.active();
    }

    /** Active state of every known integration, in a stable order. */
    public synchronized Map<String, Boolean> status() {
        Map<String, Boolean> out = new LinkedHashMap<>();
        for (String name : known.keySet()) {
            out.put(name, isActive(name));
        }
        return out;
    }

    /** Full detection results for every known integration. */
    public synchronized List<IntegrationInfo> details() {
        List<IntegrationInfo> out = new ArrayList<>();
        for (String name : known.keySet()) {
            IntegrationInfo info = infos.get(name);
            if (info != null) {
                out.add(info);
            }
        }
        return out;
    }

    public synchronized java.util.Optional<IntegrationInfo> info(String name) {
        return java.util.Optional.ofNullable(infos.get(name));
    }

    /** Applies PlaceholderAPI placeholders to {@code text}, or returns it unchanged. */
    public String applyPlaceholders(OfflinePlayer player, String text) {
        if (text == null || text.indexOf('%') < 0 || !isActive(PLACEHOLDER_API)) {
            return text;
        }
        try {
            return PlaceholderApiHook.apply(player, text);
        } catch (RuntimeException | LinkageError e) {
            logger.debug("PlaceholderAPI failed: " + e.getMessage());
            return text;
        }
    }

    /** Whether a player joined through Geyser/Floodgate (Bedrock Edition). */
    public boolean isBedrock(UUID uuid) {
        if (isActive(FLOODGATE)) {
            try {
                return FloodgateHook.isBedrock(uuid);
            } catch (RuntimeException | LinkageError e) {
                logger.debug("Floodgate check failed: " + e.getMessage());
            }
        }
        return false;
    }

    /** Reads a LuckPerms meta value for an online player, or {@code null}. */
    public String luckPermsMeta(Player player, String key) {
        if (!isActive(LUCKPERMS)) {
            return null;
        }
        try {
            return LuckPermsHook.metaValue(player, key);
        } catch (RuntimeException | LinkageError e) {
            logger.debug("LuckPerms meta lookup failed: " + e.getMessage());
            return null;
        }
    }

    /**
     * Gives a player a permission node for good (stored by LuckPerms). Returns false when LuckPerms isn't active or
     * refused; the caller decides what to tell the player. Never blocks the main thread.
     */
    public boolean grantPermission(java.util.UUID uuid, String node) {
        if (!isActive(LUCKPERMS) || node == null || node.isBlank()) {
            return false;
        }
        try {
            LuckPermsHook.addPermission(uuid, node.trim());
            return true;
        } catch (RuntimeException | LinkageError e) {
            logger.debug("LuckPerms permission grant failed: " + e.getMessage());
            return false;
        }
    }

    /** The player's LuckPerms primary group, or {@code null}. */
    public String primaryGroup(Player player) {
        if (!isActive(LUCKPERMS)) {
            return null;
        }
        try {
            return LuckPermsHook.primaryGroup(player);
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }

    /**
     * The Citizens NPC id of an entity ({@code CitizensAPI.getNPCRegistry().getNPC(entity).getId()}), or null when it
     * is not an NPC or Citizens is not active. Called by reflection so Citizens is never needed to load Nexus.
     */
    public String npcId(org.bukkit.entity.Entity entity) {
        if (entity == null || !entity.hasMetadata("NPC") || !isActive("Citizens")) {
            return null;
        }
        try {
            Class<?> api = Class.forName("net.citizensnpcs.api.CitizensAPI");
            Object registry = api.getMethod("getNPCRegistry").invoke(null);
            Object npc = registry.getClass().getMethod("getNPC", org.bukkit.entity.Entity.class).invoke(registry, entity);
            return npc == null ? null : String.valueOf(npc.getClass().getMethod("getId").invoke(npc));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            return null;
        }
    }

    /**
     * The MythicMobs mob type of an entity ({@code MythicBukkit.inst().getMobManager().getActiveMob(uuid)} then
     * {@code getMobType()}), or null for a vanilla mob or when MythicMobs is not active.
     */
    public String mythicMobType(org.bukkit.entity.Entity entity) {
        if (entity == null || !isActive("MythicMobs")) {
            return null;
        }
        try {
            Object inst = Class.forName("io.lumine.mythic.bukkit.MythicBukkit").getMethod("inst").invoke(null);
            Object mobs = inst.getClass().getMethod("getMobManager").invoke(inst);
            Object opt = mobs.getClass().getMethod("getActiveMob", java.util.UUID.class).invoke(mobs, entity.getUniqueId());
            if (opt instanceof java.util.Optional<?> o && o.isPresent()) {
                Object mob = o.get();
                return String.valueOf(mob.getClass().getMethod("getMobType").invoke(mob));
            }
            return null;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            return null;
        }
    }
}
