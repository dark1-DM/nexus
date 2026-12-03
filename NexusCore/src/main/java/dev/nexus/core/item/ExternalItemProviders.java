package dev.nexus.core.item;

import dev.nexus.core.integration.IntegrationService;
import org.bukkit.inventory.ItemStack;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * Custom item providers for ItemsAdder, MMOItems and MythicMobs. Their public APIs are called by reflection, so none of
 * them is needed to build or load Nexus, and each one is used only while it is installed and allowed in
 * integrations.yml. Every call is guarded: an API change in one of them is logged and treated as "no such item".
 */
public final class ExternalItemProviders {

    private ExternalItemProviders() {
    }

    public static List<CustomItemProvider> all(IntegrationService integrations) {
        return List.of(new ItemsAdder(integrations), new MmoItems(integrations), new MythicItems(integrations));
    }

    private abstract static class Reflective implements CustomItemProvider {
        private final IntegrationService integrations;
        private final String integration;

        Reflective(IntegrationService integrations, String integration) {
            this.integrations = integrations;
            this.integration = integration;
        }

        @Override
        public boolean available() {
            return integrations.isActive(integration);
        }

        static Object call(Object target, String method, Class<?>[] types, Object... args) throws ReflectiveOperationException {
            Class<?> type = target instanceof Class<?> c ? c : target.getClass();
            Method m = type.getMethod(method, types);
            return m.invoke(target instanceof Class<?> ? null : target, args);
        }

        static RuntimeException wrap(ReflectiveOperationException e) {
            return new IllegalStateException(e.getCause() != null ? e.getCause().toString() : e.toString(), e);
        }
    }

    /** ItemsAdder: {@code itemsadder:namespace:id} through {@code dev.lone.itemsadder.api.CustomStack}. */
    static final class ItemsAdder extends Reflective {
        ItemsAdder(IntegrationService i) {
            super(i, "ItemsAdder");
        }

        @Override
        public String namespace() {
            return "itemsadder";
        }

        private static Class<?> api() throws ClassNotFoundException {
            return Class.forName("dev.lone.itemsadder.api.CustomStack");
        }

        @Override
        public ItemStack create(String id, int amount) {
            try {
                Object stack = call(api(), "getInstance", new Class<?>[]{String.class}, id);
                return stack == null ? null : ((ItemStack) call(stack, "getItemStack", new Class<?>[0])).clone();
            } catch (ReflectiveOperationException e) {
                throw wrap(e);
            }
        }

        @Override
        public String identify(ItemStack item) {
            try {
                Object stack = call(api(), "byItemStack", new Class<?>[]{ItemStack.class}, item);
                return stack == null ? null : (String) call(stack, "getNamespacedID", new Class<?>[0]);
            } catch (ReflectiveOperationException e) {
                throw wrap(e);
            }
        }

        @Override
        @SuppressWarnings("unchecked")
        public Collection<String> ids() {
            try {
                return new ArrayList<>((Collection<String>) call(api(), "getNamespacedIdsInRegistry", new Class<?>[0]));
            } catch (ReflectiveOperationException e) {
                throw wrap(e);
            }
        }
    }

    /** MMOItems: {@code mmoitems:TYPE:ID} through {@code net.Indyuce.mmoitems.MMOItems}. */
    static final class MmoItems extends Reflective {
        MmoItems(IntegrationService i) {
            super(i, "MMOItems");
        }

        @Override
        public String namespace() {
            return "mmoitems";
        }

        private static Class<?> api() throws ClassNotFoundException {
            return Class.forName("net.Indyuce.mmoitems.MMOItems");
        }

        @Override
        public ItemStack create(String id, int amount) {
            int i = id.indexOf(':');
            if (i <= 0) {
                return null; // MMOItems ids need the type: SWORD:FIRE_BLADE
            }
            try {
                Object plugin = api().getField("plugin").get(null);
                Object types = call(plugin, "getTypes", new Class<?>[0]);
                Object type = call(types, "get", new Class<?>[]{String.class}, id.substring(0, i).toUpperCase(Locale.ROOT));
                if (type == null) {
                    return null;
                }
                Method getItem = plugin.getClass().getMethod("getItem", type.getClass(), String.class);
                return (ItemStack) getItem.invoke(plugin, type, id.substring(i + 1).toUpperCase(Locale.ROOT));
            } catch (ReflectiveOperationException e) {
                throw wrap(e);
            }
        }

        @Override
        public String identify(ItemStack item) {
            try {
                Object type = call(api(), "getTypeName", new Class<?>[]{ItemStack.class}, item);
                Object id = call(api(), "getID", new Class<?>[]{ItemStack.class}, item);
                return type == null || id == null ? null : type + ":" + id;
            } catch (ReflectiveOperationException e) {
                throw wrap(e);
            }
        }
    }

    /** MythicMobs items: {@code mythicmobs:ItemName} through {@code MythicBukkit.inst().getItemManager()}. */
    static final class MythicItems extends Reflective {
        MythicItems(IntegrationService i) {
            super(i, "MythicMobs");
        }

        @Override
        public String namespace() {
            return "mythicmobs";
        }

        private static Object manager() throws ReflectiveOperationException {
            Object inst = call(Class.forName("io.lumine.mythic.bukkit.MythicBukkit"), "inst", new Class<?>[0]);
            return call(inst, "getItemManager", new Class<?>[0]);
        }

        @Override
        public ItemStack create(String id, int amount) {
            try {
                return (ItemStack) call(manager(), "getItemStack", new Class<?>[]{String.class}, id);
            } catch (ReflectiveOperationException e) {
                throw wrap(e);
            }
        }

        @Override
        public String identify(ItemStack item) {
            try {
                return (String) call(manager(), "getMythicTypeFromItem", new Class<?>[]{ItemStack.class}, item);
            } catch (ReflectiveOperationException e) {
                throw wrap(e);
            }
        }

        @Override
        @SuppressWarnings("unchecked")
        public Collection<String> ids() {
            try {
                return new ArrayList<>((Collection<String>) call(manager(), "getItemNames", new Class<?>[0]));
            } catch (ReflectiveOperationException e) {
                throw wrap(e);
            }
        }
    }
}
