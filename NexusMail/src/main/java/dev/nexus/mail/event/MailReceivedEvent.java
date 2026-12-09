package dev.nexus.mail.event;

import dev.nexus.mail.Mail;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** A mail was stored for a player (fires on the main thread on the server that stored it). */
public final class MailReceivedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    private final Mail mail;

    public MailReceivedEvent(Mail mail) {
        this.mail = mail;
    }

    public Mail mail() {
        return mail;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
