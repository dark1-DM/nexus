package dev.nexus.core.item;

import dev.nexus.core.api.Nexus;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Custom items from NexusItems and other item plugins, by {@code namespace:id}.
 * <p>
 * Config files can name such items wherever an item is read ({@code item: "itemsadder:myitems:ruby"} in GUI items and
 * reward items). Because some plugins (ItemsAdder) load their items after the server starts, reward items keep a
 * small <em>reference</em> stack and are turned into the real item when given ({@link #resolve(ItemStack)}).
 */
public final class CustomItemService {

    /** PDC key of a reference stack; its value is the full {@code namespace:id}. */
    public static final NamespacedKey REFERENCE = new NamespacedKey("nexuscore", "custom_item_ref");

    private final Map<String, CustomItemProvider> providers = new LinkedHashMap<>();
    private final Set<String> warned = ConcurrentHashMap.newKeySet();
    private final Logger log;

    public CustomItemService(Logger log) {
        this.log = log;
    }

    public synchronized void register(CustomItemProvider provider) {
        providers.put(provider.namespace().toLowerCase(Locale.ROOT), provider);
    }

    public synchronized void unregister(String namespace) {
        providers.remove(namespace.toLowerCase(Locale.ROOT));
    }

    public synchronized List<String> namespaces() {
        return new ArrayList<>(providers.keySet());
    }

    public synchronized CustomItemProvider provider(String namespace) {
        return namespace == null ? null : providers.get(namespace.toLowerCase(Locale.ROOT));
    }

    /** True when the text looks like {@code namespace:id} with a registered namespace. */
    public boolean isReference(String text) {
        if (text == null) {
            return false;
        }
        int i = text.indexOf(':');
        return i > 0 && i < text.length() - 1 && provider(text.substring(0, i)) != null;
    }

    /** A new stack of the item, or null when it is unknown, its plugin is missing or has not loaded yet. */
    public ItemStack create(String reference, int amount) {
        if (reference == null) {
            return null;
        }
        int i = reference.indexOf(':');
        if (i <= 0) {
            return null;
        }
        CustomItemProvider p = provider(reference.substring(0, i).trim());
        if (p == null || !p.available()) {
            return null;
        }
        try {
            ItemStack item = p.create(reference.substring(i + 1).trim(), Math.max(1, amount));
            if (item != null) {
                item.setAmount(Math.max(1, amount));
            }
            return item;
        } catch (RuntimeException | LinkageError e) {
            warnOnce(reference, "Could not create custom item '" + reference + "': " + e);
            return null;
        }
    }

    /** The {@code namespace:id} of a custom item, or null for a plain item. NexusItems is asked first. */
    public String identify(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return null;
        }
        List<CustomItemProvider> list;
        synchronized (this) {
            list = new ArrayList<>(providers.values());
        }
        for (CustomItemProvider p : list) {
            if (!p.available()) {
                continue;
            }
            try {
                String id = p.identify(item);
                if (id != null) {
                    return p.namespace() + ":" + id;
                }
            } catch (RuntimeException | LinkageError e) {
                warnOnce("identify:" + p.namespace(), "Could not read " + p.namespace() + " item data: " + e);
            }
        }
        return null;
    }

    /** Known references of all available providers, for tab completion. */
    public List<String> references() {
        List<String> out = new ArrayList<>();
        List<CustomItemProvider> list;
        synchronized (this) {
            list = new ArrayList<>(providers.values());
        }
        for (CustomItemProvider p : list) {
            if (p.available()) {
                try {
                    Collection<String> ids = p.ids();
                    ids.forEach(id -> out.add(p.namespace() + ":" + id));
                } catch (RuntimeException | LinkageError ignored) {
                    // a broken plugin API only loses completions
                }
            }
        }
        return out;
    }

    /**
     * A stand-in stack that {@link #resolve} turns into the real item later; {@code display} (may be null) is what menus
     * show until then.
     */
    public static ItemStack reference(String reference, int amount, ItemStack display) {
        ItemStack stack = display == null ? new ItemStack(Material.PAPER) : display.clone();
        stack.setAmount(Math.max(1, Math.min(stack.getMaxStackSize(), amount)));
        ItemMeta meta = stack.getItemMeta();
        if (display == null) {
            meta.displayName(Component.text(reference));
        }
        meta.getPersistentDataContainer().set(REFERENCE, PersistentDataType.STRING, reference + "|" + Math.max(1, amount));
        stack.setItemMeta(meta);
        return stack;
    }

    /** The reference text of a stand-in stack, or null. */
    public static String referenceOf(ItemStack stack) {
        if (stack == null || !stack.hasItemMeta()) {
            return null;
        }
        String v = stack.getItemMeta().getPersistentDataContainer().get(REFERENCE, PersistentDataType.STRING);
        return v == null ? null : v.substring(0, v.lastIndexOf('|'));
    }

    /**
     * The real item for a stand-in stack (same amount), the stand-in itself when its item can't be made now (logged once),
     * or the stack unchanged when it is not a stand-in.
     */
    public ItemStack resolveStack(ItemStack stack) {
        if (stack == null || !stack.hasItemMeta()) {
            return stack;
        }
        String v = stack.getItemMeta().getPersistentDataContainer().get(REFERENCE, PersistentDataType.STRING);
        if (v == null) {
            return stack;
        }
        int bar = v.lastIndexOf('|');
        String ref = v.substring(0, bar);
        int amount;
        try {
            amount = Integer.parseInt(v.substring(bar + 1));
        } catch (NumberFormatException e) {
            amount = stack.getAmount();
        }
        ItemStack real = create(ref, amount);
        if (real == null) {
            warnOnce(ref, "Custom item '" + ref + "' is not available (unknown id, or its plugin is missing or still loading).");
            return stack;
        }
        return real;
    }

    /** {@link #resolveStack} through the running NexusCore; the stack unchanged when Nexus is not loaded. */
    public static ItemStack resolve(ItemStack stack) {
        return Nexus.isAvailable() ? Nexus.api().customItems().resolveStack(stack) : stack;
    }

    private void warnOnce(String key, String message) {
        if (warned.add(key)) {
            log.warning(message);
        }
    }
}
