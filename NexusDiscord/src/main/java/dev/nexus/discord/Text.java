package dev.nexus.discord;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.Locale;

/** Turns Minecraft text (components, MiniMessage, items) into plain text for Discord. */
public final class Text {

    private Text() {
    }

    public static String plain(Component component) {
        return component == null ? "" : PlainTextComponentSerializer.plainText().serialize(component);
    }

    /** MiniMessage (as used in Nexus configs) to plain text. */
    public static String mini(String miniMessage) {
        if (miniMessage == null || miniMessage.isEmpty()) {
            return "";
        }
        try {
            return plain(MiniMessage.miniMessage().deserialize(miniMessage)).replaceAll("§[0-9a-fk-orx]", "");
        } catch (RuntimeException e) {
            return MiniMessage.miniMessage().stripTags(miniMessage);
        }
    }

    /** The item's custom name, or its material name made readable ("Diamond Sword"). */
    public static String item(ItemStack item) {
        if (item == null) {
            return "";
        }
        ItemMeta meta = item.getItemMeta();
        if (meta != null && meta.hasDisplayName()) {
            return plain(meta.displayName());
        }
        StringBuilder sb = new StringBuilder();
        for (String word : item.getType().name().toLowerCase(Locale.ROOT).split("_")) {
            if (!word.isEmpty()) {
                sb.append(sb.isEmpty() ? "" : " ").append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
            }
        }
        return sb.toString();
    }
}
