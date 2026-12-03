package dev.nexus.menus.bedrock;

import org.bukkit.entity.Player;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * Sends native Bedrock forms. The real implementation talks to Floodgate; tests use a fake. Every callback runs on
 * the server's main thread. {@code onClosed} runs when the player closes the form without choosing.
 */
public interface FormBridge {

    /** True when the player joined through Geyser/Floodgate. */
    boolean isBedrock(Player player);

    /** A list of buttons; {@code onClick} receives the index of the pressed button. */
    boolean sendButtons(Player player, String title, String content, List<String> buttons, IntConsumer onClick, Runnable onClosed);

    /** A yes/no dialog; {@code onAnswer} receives true for the first button. */
    boolean sendModal(Player player, String title, String content, String yes, String no, Consumer<Boolean> onAnswer, Runnable onClosed);

    /** A single text field. */
    boolean sendInput(Player player, String title, String label, String placeholder, Consumer<String> onInput, Runnable onClosed);
}
