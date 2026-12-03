package dev.nexus.menus;

import dev.nexus.core.message.Placeholders;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.Map;
import java.util.function.Consumer;

/**
 * A yes/no confirmation menu for important actions (deleting a home, buying an expensive item, ...).
 * Its layout lives in NexusMenus' menus.yml under {@code menus.confirm}; the {@code info} item shows what is being
 * confirmed. The confirm action runs at most once.
 * <pre>
 * ConfirmMenu.builder(plugin)
 *     .question("Delete home &lt;home&gt;?").placeholders(Placeholders.of("home", name))
 *     .onConfirm(p -&gt; deleteHome(p, name))
 *     .parent(homesMenu)          // cancel / back returns here
 *     .open(player);
 * </pre>
 */
public final class ConfirmMenu extends Menu {

    private final MenuTemplate template;
    private final Placeholders placeholders;
    private final ItemStack infoItem;
    private final Consumer<Player> onConfirm;
    private final Consumer<Player> onCancel;
    private final net.kyori.adventure.text.Component question;
    private boolean done;

    private ConfirmMenu(Plugin owner, MenuTemplate template, Placeholders placeholders, ItemStack infoItem,
                        Consumer<Player> onConfirm, Consumer<Player> onCancel, net.kyori.adventure.text.Component question) {
        super(owner, template.title(placeholders), template.rows());
        this.question = question;
        this.template = template;
        this.placeholders = placeholders;
        this.infoItem = infoItem;
        this.onConfirm = onConfirm;
        this.onCancel = onCancel;
        template.configure(this);
    }

    /** The question being asked, with placeholders applied. */
    public net.kyori.adventure.text.Component question() {
        return question;
    }

    /** Confirms for the player (runs the confirm action at most once). */
    public void confirm(Player player) {
        if (done) {
            return;
        }
        done = true;
        player.closeInventory();
        onConfirm.accept(player);
    }

    /** Cancels for the player: runs the cancel action, or goes back to the parent menu. */
    public void cancel(Player player) {
        if (done) {
            return;
        }
        done = true;
        if (onCancel != null) {
            onCancel.accept(player);
        } else {
            back(player);
        }
    }

    public static Builder builder(Plugin owner) {
        return new Builder(owner);
    }

    @Override
    protected void render() {
        template.apply(this, placeholders, Map.of(
                "confirm", click -> confirm(click.player()),
                "cancel", click -> cancel(click.player())));
        if (infoItem != null) {
            for (int slot : template.slots('i')) {
                set(slot, infoItem);
            }
        }
    }

    public static final class Builder {
        private final Plugin owner;
        private String question = "Are you sure?";
        private Placeholders placeholders = Placeholders.create();
        private ItemStack infoItem;
        private Consumer<Player> onConfirm = p -> { };
        private Consumer<Player> onCancel;
        private Menu parent;
        private ConfigurationSection layout;

        private Builder(Plugin owner) {
            this.owner = owner;
        }

        /** Question shown as the {@code <question>} placeholder in the title and info item (MiniMessage allowed). */
        public Builder question(String question) {
            this.question = question;
            return this;
        }

        public Builder placeholders(Placeholders placeholders) {
            this.placeholders = placeholders;
            return this;
        }

        /** Replaces the default info item (slot {@code i} in the layout). */
        public Builder infoItem(ItemStack item) {
            this.infoItem = item;
            return this;
        }

        public Builder onConfirm(Consumer<Player> action) {
            this.onConfirm = action;
            return this;
        }

        /** Runs on cancel. Default: go back to the parent menu, or close. */
        public Builder onCancel(Consumer<Player> action) {
            this.onCancel = action;
            return this;
        }

        public Builder parent(Menu parent) {
            this.parent = parent;
            return this;
        }

        /** Uses a plugin's own confirm layout instead of NexusMenus' {@code menus.confirm}. */
        public Builder layout(ConfigurationSection section) {
            this.layout = section;
            return this;
        }

        public ConfirmMenu build() {
            ConfigurationSection section = layout != null ? layout : GuiContext.menu("confirm");
            if (section == null) {
                throw new IllegalStateException("NexusMenus menus.yml has no menus.confirm section");
            }
            MenuTemplate template = MenuTemplate.from(section);
            Placeholders ph = Placeholders.create().addAll(placeholders);
            net.kyori.adventure.text.Component q = dev.nexus.core.message.TextFormatter.parse(ph.applyBraces(question), ph.toResolvers());
            ph.add("question", q);
            ConfirmMenu menu = new ConfirmMenu(owner, template, ph, infoItem, onConfirm, onCancel, q);
            menu.parent(parent);
            return menu;
        }

        public ConfirmMenu open(Player player) {
            ConfirmMenu menu = build();
            menu.open(player);
            return menu;
        }
    }
}
