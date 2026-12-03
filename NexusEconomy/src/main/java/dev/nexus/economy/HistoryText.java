package dev.nexus.economy;

import dev.nexus.core.message.Placeholders;

import java.text.SimpleDateFormat;
import java.util.Date;

/** Shared wording of history rows for chat and menus (messages.yml {@code types.*}). */
public final class HistoryText {

    private HistoryText() {
    }

    public static Placeholders placeholders(NexusEconomy plugin, Transaction t) {
        String description = plugin.messages().file().getString("types." + t.type().name(), t.type().name())
                .replace("<other>", nz(t.otherName(), "?"))
                .replace("<source>", nz(t.source(), "a plugin"))
                .replace("<actor>", nz(t.actor(), "console"));
        String time = new SimpleDateFormat(plugin.nexus().configs().load(plugin.nexus().plugin(), "config.yml")
                .getString("formats.date-time", "yyyy-MM-dd HH:mm")).format(new Date(t.time()));
        String sign = t.amount() > 0 ? "+" : "";
        return Placeholders.of("time", time, "description", description, "balance", plugin.bank().format(t.balanceAfter()))
                .add("amount", sign + plugin.bank().format(t.amount()))
                .parsed("amount_colored", (t.amount() >= 0 ? "<#5CE1A0>" : "<#FF5C7A>")
                        + dev.nexus.core.message.TextFormatter.escape(sign + plugin.bank().format(t.amount())))
                .add("type", t.type().name());
    }

    private static String nz(String s, String def) {
        return s == null || s.isBlank() ? def : s;
    }
}
