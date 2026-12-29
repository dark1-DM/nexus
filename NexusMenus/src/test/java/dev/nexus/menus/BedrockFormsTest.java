package dev.nexus.menus;

import dev.nexus.core.NexusCore;
import dev.nexus.menus.bedrock.FormBridge;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The Bedrock form view, driven through a fake Floodgate bridge. */
class BedrockFormsTest {

    /** Records the last form sent and lets the test press its buttons. */
    static final class FakeBridge implements FormBridge {
        final Set<UUID> bedrock = new HashSet<>();
        String kind;
        String title;
        String content;
        List<String> buttons = List.of();
        IntConsumer onClick;
        Consumer<Boolean> onAnswer;
        Consumer<String> onInput;
        Runnable onClosed;
        int sent;

        @Override
        public boolean isBedrock(Player player) {
            return bedrock.contains(player.getUniqueId());
        }

        @Override
        public boolean sendButtons(Player player, String title, String content, List<String> buttons, IntConsumer onClick, Runnable onClosed) {
            this.kind = "buttons";
            this.title = title;
            this.content = content;
            this.buttons = buttons;
            this.onClick = onClick;
            this.onClosed = onClosed;
            sent++;
            return true;
        }

        @Override
        public boolean sendModal(Player player, String title, String content, String yes, String no, Consumer<Boolean> onAnswer, Runnable onClosed) {
            this.kind = "modal";
            this.title = title;
            this.content = content;
            this.buttons = List.of(yes, no);
            this.onAnswer = onAnswer;
            this.onClosed = onClosed;
            sent++;
            return true;
        }

        @Override
        public boolean sendInput(Player player, String title, String label, String placeholder, Consumer<String> onInput, Runnable onClosed) {
            this.kind = "input";
            this.title = title;
            this.content = label;
            this.onInput = onInput;
            this.onClosed = onClosed;
            sent++;
            return true;
        }
    }

    /** Two pages of buttons, a display item, a filler and a toggle that refreshes in place. */
    static final class ShopMenu extends Menu {
        final AtomicInteger bought = new AtomicInteger();
        boolean flag;
        Menu next;

        ShopMenu(Plugin owner) {
            super(owner, Component.text("Shop"), 3);
        }

        @Override
        protected void render() {
            ItemStack filler = dev.nexus.core.item.ItemBuilder.of(Material.BLACK_STAINED_GLASS_PANE).name(" ").hideTooltip(true).build();
            set(0, filler);
            set(4, dev.nexus.core.item.ItemBuilder.of(Material.GOLD_INGOT).name("Balance").lore(List.of("100 coins"), null).build());
            set(11, dev.nexus.core.item.ItemBuilder.of(Material.DIAMOND).name("Buy diamond").lore(List.of("Costs 10"), null).build(),
                    click -> bought.incrementAndGet());
            set(13, dev.nexus.core.item.ItemBuilder.of(Material.LEVER).name(flag ? "Flag on" : "Flag off").build(),
                    click -> {
                        flag = !flag;
                        refresh();
                    });
            set(15, dev.nexus.core.item.ItemBuilder.of(Material.CHEST).name("Open other").build(),
                    click -> next.parent(this).open(click.player()));
            set(22, dev.nexus.core.item.ItemBuilder.of(Material.BARRIER).name("Close").build(),
                    click -> click.player().closeInventory());
        }
    }

    static final class OtherMenu extends Menu {
        OtherMenu(Plugin owner) {
            super(owner, Component.text("Other"), 1);
        }

        @Override
        protected void render() {
            set(0, dev.nexus.core.item.ItemBuilder.of(Material.ARROW).name("Back").build(), click -> back(click.player()));
        }
    }

    private ServerMock server;
    private NexusCore core;
    private NexusMenus menus;
    private FakeBridge bridge;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        menus = MockBukkit.load(NexusMenus.class);
        menus.settings().set("bedrock.forms", true);
        menus.forms().configure(menus.settings().getSection("bedrock"));
        bridge = new FakeBridge();
        menus.forms().setBridge(bridge);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private PlayerMock bedrockPlayer() {
        PlayerMock p = server.addPlayer();
        bridge.bedrock.add(p.getUniqueId());
        return p;
    }

    private static boolean chestOpen(PlayerMock p) {
        var top = p.getOpenInventory().getTopInventory();
        return top != null && top.getHolder(false) instanceof Menu;
    }

    @Test
    void javaPlayersKeepChestMenus() {
        PlayerMock p = server.addPlayer();
        ShopMenu menu = new ShopMenu(menus);
        assertTrue(menu.open(p));
        assertSame(menu, p.getOpenInventory().getTopInventory().getHolder());
        assertEquals(0, bridge.sent);
    }

    @Test
    void bedrockPlayersGetButtonsInSlotOrderAndActionsRunOnce() {
        PlayerMock p = bedrockPlayer();
        ShopMenu menu = new ShopMenu(menus);
        menu.next = new OtherMenu(menus);
        assertTrue(menu.open(p));
        assertFalse(chestOpen(p), "no chest menu for a Bedrock player");
        assertEquals("buttons", bridge.kind);
        assertEquals("Shop", bridge.title);
        assertEquals(4, bridge.buttons.size(), "filler and display items are not buttons");
        assertTrue(bridge.buttons.getFirst().startsWith("Buy diamond"));
        assertTrue(bridge.buttons.getFirst().contains("Costs 10"), "first lore line under the button name");
        assertTrue(bridge.content.contains("Balance") && bridge.content.contains("100 coins"), "display items become text");

        int before = bridge.sent;
        bridge.onClick.accept(0);
        assertEquals(1, menu.bought.get());
        assertEquals(before, bridge.sent, "an action that neither opens nor refreshes closes the form");

        bridge.onClick.accept(99); // invalid index from a modified client
        assertEquals(1, menu.bought.get());
    }

    /** Hex colours become Bedrock-safe named colours (a Java hex code shows as the wrong colour, often black, there). */
    @Test
    void formTextHasNoHexColours() {
        PlayerMock p = bedrockPlayer();
        Menu menu = new Menu(menus, dev.nexus.core.message.TextFormatter.parse("<gradient:#7F5AF0:#4F8CFF>WARPS</gradient>"), 1) {
            @Override
            protected void render() {
                set(0, dev.nexus.core.item.ItemBuilder.of(Material.DIAMOND).name("<#5CE1A0>Create").build(), click -> { });
            }
        };
        assertTrue(menu.open(p));
        assertFalse(bridge.title.contains("§x"), bridge.title);
        assertFalse(bridge.buttons.getFirst().contains("§x"), bridge.buttons.getFirst());
        assertTrue(bridge.buttons.getFirst().matches("§[0-9a-f]Create"), "one named colour: " + bridge.buttons.getFirst());
    }

    @Test
    void refreshReshowsAndNavigationOpensTheNextForm() {
        PlayerMock p = bedrockPlayer();
        ShopMenu menu = new ShopMenu(menus);
        OtherMenu other = new OtherMenu(menus);
        menu.next = other;
        menu.open(p);

        bridge.onClick.accept(1); // toggle -> refresh
        assertTrue(menu.flag);
        assertTrue(bridge.buttons.get(1).startsWith("Flag on"), "refreshed form shown again");

        bridge.onClick.accept(2); // open other menu
        assertEquals("Other", bridge.title);
        int sent = bridge.sent;
        bridge.onClick.accept(0); // back
        assertEquals("Shop", bridge.title);
        assertEquals(sent + 1, bridge.sent, "back shows the parent exactly once");
    }

    @Test
    void confirmMenusBecomeYesNoDialogs() {
        PlayerMock p = bedrockPlayer();
        AtomicInteger confirmed = new AtomicInteger();
        ConfirmMenu.builder(menus).question("Delete home <home>?")
                .placeholders(dev.nexus.core.message.Placeholders.of("home", "base"))
                .onConfirm(pl -> confirmed.incrementAndGet()).open(p);
        assertEquals("modal", bridge.kind);
        assertEquals("Delete home base?", bridge.content);
        bridge.onAnswer.accept(true);
        bridge.onAnswer.accept(true);
        assertEquals(1, confirmed.get(), "confirm runs once");

        ShopMenu parent = new ShopMenu(menus);
        AtomicInteger confirmed2 = new AtomicInteger();
        ConfirmMenu.builder(menus).onConfirm(pl -> confirmed2.incrementAndGet()).parent(parent).open(p);
        bridge.onAnswer.accept(false);
        assertEquals(0, confirmed2.get());
        assertEquals("Shop", bridge.title, "cancel returns to the parent form");
    }

    @Test
    void permissionsAndChestOnlyAreRespected() {
        PlayerMock p = bedrockPlayer();
        ShopMenu locked = new ShopMenu(menus);
        locked.permission("test.locked");
        assertFalse(locked.open(p));
        assertEquals(0, bridge.sent);

        ShopMenu grid = new ShopMenu(menus);
        grid.bedrockForm(false);
        assertTrue(grid.open(p));
        assertTrue(chestOpen(p), "menus marked chest-only stay chest menus");

        menus.settings().set("bedrock.chest-only", List.of("shop"));
        menus.forms().configure(menus.settings().getSection("bedrock"));
        p.closeInventory();
        assertTrue(new ShopMenu(menus).open(p));
        assertTrue(chestOpen(p), "chest-only list in config");
    }

    @Test
    void chatPromptsBecomeTextFieldsForBedrock() throws Exception {
        PlayerMock p = bedrockPlayer();
        CompletableFuture<Optional<String>> answer = core.chatInput().request(p, "<gray>Name your home");
        assertEquals("input", bridge.kind);
        assertEquals("§7Name your home", bridge.content);
        bridge.onInput.accept("base");
        assertEquals(Optional.of("base"), answer.getNow(null));

        CompletableFuture<Optional<String>> closed = core.chatInput().request(p, "Name");
        bridge.onClosed.run();
        assertEquals(Optional.empty(), closed.getNow(null));

        PlayerMock java = server.addPlayer();
        int sent = bridge.sent;
        CompletableFuture<Optional<String>> javaAnswer = core.chatInput().request(java, "Name");
        assertEquals(sent, bridge.sent, "Java players are prompted in chat");
        assertNull(javaAnswer.getNow(null));
        assertTrue(core.chatInput().submit(java, "home"));
        assertNotNull(javaAnswer.getNow(null));
    }

    @Test
    void aButtonWithMoreThanOneClickAsksWhichOne() {
        PlayerMock p = bedrockPlayer();
        List<org.bukkit.event.inventory.ClickType> seen = new ArrayList<>();
        Menu menu = new Menu(menus, Component.text("Friends"), 1) {
            @Override
            protected void render() {
                set(0, MenuItem.of(dev.nexus.core.item.ItemBuilder.of(Material.PLAYER_HEAD).name("Alex").lore(List.of("Right click to remove"), null).build(),
                        click -> seen.add(click.type())).also(org.bukkit.event.inventory.ClickType.RIGHT));
            }
        };
        menu.open(p);
        bridge.onClick.accept(0);
        assertEquals("Alex", bridge.title.replaceAll("§.", ""));
        assertEquals(List.of("Tap", "Right click", "Back"), bridge.buttons);
        assertTrue(seen.isEmpty(), "nothing runs before the choice");
        bridge.onClick.accept(1);
        assertEquals(List.of(org.bukkit.event.inventory.ClickType.RIGHT), seen);

        menu.open(p);
        bridge.onClick.accept(0);
        bridge.onClick.accept(2); // back
        assertEquals("Friends", bridge.title);
        assertEquals(1, seen.size());
    }

    @Test
    void aPermissionLostWhileTheMenuIsOpenStopsClicks() {
        PlayerMock p = server.addPlayer();
        AtomicInteger clicked = new AtomicInteger();
        Menu menu = new Menu(menus, Component.text("Staff"), 1) {
            @Override
            protected void render() {
                set(0, dev.nexus.core.item.ItemBuilder.of(Material.DIAMOND).name("Do").build(), click -> clicked.incrementAndGet());
            }
        };
        menu.permission("test.staff");
        var grant = p.addAttachment(menus, "test.staff", true);
        assertTrue(menu.open(p));
        p.removeAttachment(grant);
        p.simulateInventoryClick(p.getOpenInventory(), org.bukkit.event.inventory.ClickType.LEFT, 0);
        server.getScheduler().performTicks(1);
        assertEquals(0, clicked.get());
        assertFalse(chestOpen(p), "the menu closes");
    }

    @Test
    void formsOffByDefault() {
        menus.settings().set("bedrock.forms", false);
        menus.forms().configure(menus.settings().getSection("bedrock"));
        PlayerMock p = bedrockPlayer();
        new ShopMenu(menus).open(p);
        assertTrue(chestOpen(p));
        assertEquals(0, bridge.sent);
    }
}
