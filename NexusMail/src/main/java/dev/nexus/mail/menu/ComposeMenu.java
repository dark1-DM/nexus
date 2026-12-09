package dev.nexus.mail.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.mail.MailDraft;
import dev.nexus.mail.MailResult;
import dev.nexus.mail.NexusMail;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.Menu;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Writes a mail: recipient, text, money and items. Items are attached by clicking them in your own inventory while this
 * menu is open (left click: the whole stack, right click: one more of that stack); nothing is taken from the inventory
 * until the mail is sent, and clicking an attached item here detaches it.
 */
public final class ComposeMenu extends Menu {

    private final NexusMail plugin;
    private final MenuTemplate template;

    public ComposeMenu(NexusMail plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("compose")));
    }

    private ComposeMenu(NexusMail plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
        bedrockForm(false); // items are attached by clicking the own inventory, which a form can't do
    }

    private MailDraft draft() {
        return plugin.mail().draft(viewer().getUniqueId());
    }

    @Override
    protected void render() {
        Player viewer = viewer();
        if (viewer == null) {
            return;
        }
        MailDraft draft = draft();
        var settings = plugin.mail().settings();
        boolean bypass = plugin.nexus().permissions().has(viewer, "nexusmail.bypass.postage");
        double postage = bypass ? 0 : settings.postage() + settings.postagePerItem() * draft.items().size();
        var eco = plugin.nexus().economy();
        Placeholders ph = Placeholders.create()
                .add("player", draft.recipientName() == null ? plugin.messages().text("menus.compose.no-recipient", "nobody yet", viewer) : draft.recipientName())
                .add("money", eco.isAvailable() ? eco.format(draft.money()) : String.valueOf(draft.money()))
                .add("items", draft.items().size()).add("max-items", settings.maxItems())
                .add("postage", eco.isAvailable() ? eco.format(postage) : String.valueOf(postage))
                .add("length", draft.message().length()).add("max", settings.maxMessageLength());
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("recipient", click -> new PickerMenu(plugin).parent(this).open(click.player()));
        actions.put("message", click -> MailMenus.prompt(plugin, click.player(), "menus.compose.prompt-message",
                "<gray>Type your message in chat (or <white>cancel</white>).", text -> MailMenus.onMain(plugin, () -> {
                    if (text.strip().length() > settings.maxMessageLength()) {
                        plugin.messages().send(click.player(), MailResult.TOO_LONG.messageKey(), Placeholders.of("max", settings.maxMessageLength()));
                    } else {
                        draft().message(text.strip());
                    }
                    open(click.player());
                })));
        actions.put("money", click -> MailMenus.prompt(plugin, click.player(), "menus.compose.prompt-money",
                "<gray>Type the amount of money to attach (0 for none).", text -> MailMenus.onMain(plugin, () -> {
                    try {
                        double amount = Double.parseDouble(text.strip().replace(',', '.'));
                        if (Double.isNaN(amount) || Double.isInfinite(amount) || amount < 0
                                || (settings.maxMoney() > 0 && amount > settings.maxMoney())) {
                            plugin.messages().send(click.player(), MailResult.BAD_MONEY.messageKey());
                        } else {
                            draft().money(amount);
                        }
                    } catch (NumberFormatException e) {
                        plugin.messages().send(click.player(), MailResult.BAD_MONEY.messageKey());
                    }
                    open(click.player());
                })));
        actions.put("send", click -> send(click.player()));
        actions.put("clear", click -> {
            draft().clear();
            plugin.nexus().sounds().play(click.player(), "click");
            refresh();
        });
        template.apply(this, ph, actions);
        List<Integer> slots = template.slots('.');
        int index = 0;
        for (Map.Entry<Integer, ItemStack> entry : draft.items().entrySet()) {
            if (index >= slots.size()) {
                break;
            }
            int invSlot = entry.getKey();
            ItemStack shown = ItemBuilder.from(entry.getValue().clone())
                    .addLore(List.of(plugin.messages().text("menus.compose.detach-hint", "<red>Click to detach", viewer)), Placeholders.create()).build();
            set(slots.get(index++), MenuItem.of(shown, click -> {
                draft().items().remove(invSlot);
                plugin.nexus().sounds().play(click.player(), "click");
                refresh();
            }));
        }
        if (!settings.allowItems() || !plugin.nexus().permissions().has(viewer, "nexusmail.attach.items")) {
            template.slots('.').forEach(slot -> set(slot, (MenuItem) null));
        }
        if (!settings.allowMoney() || !plugin.nexus().permissions().has(viewer, "nexusmail.attach.money")) {
            template.slots('$').forEach(slot -> set(slot, (MenuItem) null));
        }
    }

    @Override
    protected void onBottomClick(MenuClick click) {
        Player player = click.player();
        var settings = plugin.mail().settings();
        if (!settings.allowItems() || !plugin.nexus().permissions().has(player, "nexusmail.attach.items")) {
            plugin.messages().send(player, MailResult.NO_PERMISSION.messageKey());
            return;
        }
        int slot = click.slot();
        ItemStack stack = player.getInventory().getItem(slot);
        if (slot < 0 || slot >= 36 || stack == null || stack.getType().isAir()) {
            return;
        }
        if (settings.blockedMaterials().contains(stack.getType())) {
            plugin.messages().send(player, MailResult.BLOCKED_ITEM.messageKey());
            plugin.nexus().sounds().play(player, "error");
            return;
        }
        MailDraft draft = draft();
        ItemStack attached = draft.items().get(slot);
        if (attached == null && draft.items().size() >= settings.maxItems()) {
            plugin.messages().send(player, MailResult.TOO_MANY_ITEMS.messageKey(), Placeholders.of("max", settings.maxItems()));
            plugin.nexus().sounds().play(player, "error");
            return;
        }
        ItemStack next = stack.clone();
        if (click.isRight()) {
            int amount = attached == null || !attached.isSimilar(stack) ? 1 : Math.min(stack.getAmount(), attached.getAmount() + 1);
            next.setAmount(amount);
        }
        draft.items().put(slot, next);
        plugin.nexus().sounds().play(player, "click");
        refresh();
    }

    private void send(Player player) {
        MailDraft draft = draft();
        if (draft.recipient() == null) {
            plugin.messages().send(player, MailResult.NO_RECIPIENT.messageKey());
            plugin.nexus().sounds().play(player, "error");
            return;
        }
        var recipient = draft.recipient();
        MailMenus.reportLater(plugin, player,
                plugin.mail().send(player, recipient, draft.recipientName(), draft.message(), draft.money(), new java.util.LinkedHashMap<>(draft.items())),
                result -> {
                    if (result.success()) {
                        draft.clear();
                        back(player);
                    } else {
                        refresh();
                    }
                });
    }
}
