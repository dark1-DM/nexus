package dev.nexus.skills.hook;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.Locale;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Reads skill levels from AuraSkills (2.x API) through reflection, so NexusSkills neither needs AuraSkills to run
 * nor breaks when it is missing. When AuraSkills owns skills, NexusSkills pays no XP of its own, so players never get
 * XP or level rewards twice for the same action.
 */
public final class AuraSkillsHook {

    private final Logger log;
    private Object api;
    private Method getUser;
    private Method getSkillLevel;
    private Method getSkillXp;
    private Class<?> skillsEnum;
    private Method registryGetSkill;
    private Object registry;
    private Method namespacedOf;

    private AuraSkillsHook(Logger log) {
        this.log = log;
    }

    /** The hook, or null when AuraSkills isn't installed, isn't enabled or its API can't be read. */
    public static AuraSkillsHook tryCreate(Logger log) {
        Plugin p = Bukkit.getPluginManager().getPlugin("AuraSkills");
        if (p == null || !p.isEnabled()) {
            return null;
        }
        AuraSkillsHook hook = new AuraSkillsHook(log);
        try {
            ClassLoader cl = p.getClass().getClassLoader();
            Class<?> apiClass = Class.forName("dev.aurelium.auraskills.api.AuraSkillsApi", true, cl);
            hook.api = apiClass.getMethod("get").invoke(null);
            hook.getUser = apiClass.getMethod("getUser", UUID.class);
            Class<?> skillInterface = Class.forName("dev.aurelium.auraskills.api.skill.Skill", true, cl);
            Class<?> userClass = Class.forName("dev.aurelium.auraskills.api.user.SkillsUser", true, cl);
            hook.getSkillLevel = userClass.getMethod("getSkillLevel", skillInterface);
            hook.getSkillXp = userClass.getMethod("getSkillXp", skillInterface);
            hook.skillsEnum = Class.forName("dev.aurelium.auraskills.api.skill.Skills", true, cl);
            try {
                hook.registry = apiClass.getMethod("getGlobalRegistry").invoke(hook.api);
                Class<?> nsId = Class.forName("dev.aurelium.auraskills.api.registry.NamespacedId", true, cl);
                hook.namespacedOf = nsId.getMethod("of", String.class, String.class);
                hook.registryGetSkill = hook.registry.getClass().getMethod("getSkill", nsId);
            } catch (ReflectiveOperationException e) {
                hook.registry = null; // custom skills unavailable; the built-in ones still work
            }
            return hook;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            log.warning("AuraSkills " + p.getPluginMeta().getVersion() + " is installed but its API could not be read ("
                    + e.getClass().getSimpleName() + "); NexusSkills keeps its own levels.");
            return null;
        }
    }

    private Object skill(String id) throws ReflectiveOperationException {
        String key = id.toLowerCase(Locale.ROOT);
        for (Object constant : skillsEnum.getEnumConstants()) {
            if (((Enum<?>) constant).name().equalsIgnoreCase(key)) {
                return constant;
            }
        }
        if (registry != null) {
            String ns = key.contains("/") ? key.substring(0, key.indexOf('/')) : "auraskills";
            String name = key.contains("/") ? key.substring(key.indexOf('/') + 1) : key;
            return registryGetSkill.invoke(registry, namespacedOf.invoke(null, ns, name));
        }
        return null;
    }

    /** AuraSkills level, or -1 when the player or skill isn't known to AuraSkills. */
    public int level(UUID uuid, String auraSkill) {
        try {
            Object user = getUser.invoke(api, uuid);
            Object skill = user == null ? null : skill(auraSkill);
            if (skill == null) {
                return -1;
            }
            Object v = getSkillLevel.invoke(user, skill);
            return v instanceof Number n ? n.intValue() : -1;
        } catch (ReflectiveOperationException | RuntimeException e) {
            log.fine("AuraSkills level lookup failed: " + e);
            return -1;
        }
    }

    /** AuraSkills XP towards the next level, or -1. */
    public double xp(UUID uuid, String auraSkill) {
        try {
            Object user = getUser.invoke(api, uuid);
            Object skill = user == null ? null : skill(auraSkill);
            if (skill == null) {
                return -1;
            }
            Object v = getSkillXp.invoke(user, skill);
            return v instanceof Number n ? n.doubleValue() : -1;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return -1;
        }
    }
}
