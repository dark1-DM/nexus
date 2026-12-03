package dev.nexus.core.input;

import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.message.TextFormatter;
import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Asks a player to type a value in chat (e.g. a new home name or an auction search).
 * The typed message is hidden from other players. The returned future completes on the main thread with
 * the text, or empty if the player typed a cancel word, timed out or left.
 */
public final class ChatInputService implements Listener {

    private final Plugin plugin;
    private final MessageBundle messages;
    private final Map<UUID, Prompt> prompts = new ConcurrentHashMap<>();
    private final List<String> cancelWords = new CopyOnWriteArrayList<>(List.of("cancel"));
    private volatile int defaultTimeoutSeconds = 30;
    private volatile PromptPresenter presenter;

    /**
     * Shows a prompt some other way than chat (NexusMenus uses a Bedrock text form). Return true when the prompt was
     * shown; the presenter then answers with {@link #submit(Player, String)} or {@link #cancel(Player)}.
     */
    @FunctionalInterface
    public interface PromptPresenter {
        boolean present(Player player, String promptText, int timeoutSeconds);
    }

    /** Installs (or with null removes) a {@link PromptPresenter}. */
    public void setPresenter(PromptPresenter presenter) {
        this.presenter = presenter;
    }

    private static final class Prompt {
        final CompletableFuture<Optional<String>> future = new CompletableFuture<>();
        BukkitTask timeout;
    }

    public ChatInputService(Plugin plugin, MessageBundle messages) {
        this.plugin = plugin;
        this.messages = messages;
    }

    public void configure(List<String> cancelWords, int timeoutSeconds) {
        this.cancelWords.clear();
        cancelWords.forEach(w -> this.cancelWords.add(w.toLowerCase(Locale.ROOT)));
        this.defaultTimeoutSeconds = Math.max(5, timeoutSeconds);
    }

    /**
     * Prompts the player. {@code promptText} is shown first (MiniMessage/legacy); NexusCore then shows its
     * {@code input.hint} message with the cancel word and timeout.
     */
    public CompletableFuture<Optional<String>> request(Player player, String promptText) {
        return request(player, promptText, defaultTimeoutSeconds);
    }

    public CompletableFuture<Optional<String>> request(Player player, String promptText, int timeoutSeconds) {
        Prompt old = prompts.remove(player.getUniqueId());
        if (old != null) {
            complete(old, Optional.empty());
        }
        Prompt prompt = new Prompt();
        prompts.put(player.getUniqueId(), prompt);
        PromptPresenter custom = presenter;
        boolean shown = false;
        if (custom != null) {
            try {
                shown = custom.present(player, promptText, timeoutSeconds);
            } catch (RuntimeException e) {
                plugin.getLogger().log(java.util.logging.Level.WARNING, "Prompt presenter failed; using chat", e);
            }
        }
        if (!shown) {
            if (promptText != null && !promptText.isEmpty()) {
                player.sendMessage(TextFormatter.parse(promptText));
            }
            messages.send(player, "input.hint", Placeholders.of(
                    "cancel_word", cancelWords.isEmpty() ? "cancel" : cancelWords.getFirst(),
                    "seconds", timeoutSeconds));
        }
        prompt.timeout = plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (prompts.remove(player.getUniqueId(), prompt)) {
                messages.send(player, "input.timed-out");
                complete(prompt, Optional.empty());
            }
        }, timeoutSeconds * 20L);
        return prompt.future;
    }

    public boolean isAwaiting(Player player) {
        return prompts.containsKey(player.getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        Prompt prompt = prompts.remove(player.getUniqueId());
        if (prompt == null) {
            return;
        }
        event.setCancelled(true);
        String text = TextFormatter.plain(event.message()).trim();
        boolean cancelled = cancelWords.contains(text.toLowerCase(Locale.ROOT));
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (cancelled) {
                messages.send(player, "input.cancelled");
                complete(prompt, Optional.empty());
            } else {
                complete(prompt, Optional.of(text));
            }
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Prompt prompt = prompts.remove(event.getPlayer().getUniqueId());
        if (prompt != null) {
            complete(prompt, Optional.empty());
        }
    }

    /** Test/support hook: feeds text as if the player typed it (main thread). */
    public boolean submit(Player player, String text) {
        Prompt prompt = prompts.remove(player.getUniqueId());
        if (prompt == null) {
            return false;
        }
        if (cancelWords.contains(text.trim().toLowerCase(Locale.ROOT))) {
            messages.send(player, "input.cancelled");
            complete(prompt, Optional.empty());
        } else {
            complete(prompt, Optional.of(text.trim()));
        }
        return true;
    }

    /** Cancels the player's open prompt (as if they typed the cancel word). Main thread. */
    public boolean cancel(Player player) {
        Prompt prompt = prompts.remove(player.getUniqueId());
        if (prompt == null) {
            return false;
        }
        messages.send(player, "input.cancelled");
        complete(prompt, Optional.empty());
        return true;
    }

    public void cancelAll() {
        for (Prompt prompt : prompts.values()) {
            complete(prompt, Optional.empty());
        }
        prompts.clear();
    }

    private static void complete(Prompt prompt, Optional<String> value) {
        if (prompt.timeout != null) {
            prompt.timeout.cancel();
        }
        prompt.future.complete(value);
    }
}
