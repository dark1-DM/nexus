package dev.nexus.permissions.model;

import java.util.List;
import java.util.Locale;

/** An ordered list of groups players are promoted and demoted along, e.g. default > member > vip > mvp. */
public record Track(String name, List<String> groups) {

    public Track {
        name = name.toLowerCase(Locale.ROOT);
        groups = groups.stream().map(g -> g.toLowerCase(Locale.ROOT)).toList();
    }

    public Track withGroups(List<String> groups) {
        return new Track(name, groups);
    }
}
