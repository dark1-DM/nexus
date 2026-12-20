package dev.nexus.alliances;

/** An organisation that can have relations: a guild, a town or anything a plugin registers. {@code kind} names the provider. */
public record Org(String kind, String id, String name) {

    public String key() {
        return kind + ":" + id;
    }
}
