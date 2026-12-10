package dev.nexus.pluginmanager;

import java.util.List;

/**
 * What a jar file in the plugins folder declares about itself, read straight from its {@code plugin.yml} or
 * {@code paper-plugin.yml}. Used to find jars that are present but were not loaded.
 *
 * @param file        jar file name
 * @param name        declared plugin name
 * @param version     declared version, or an empty string
 * @param descriptor  which file was read: {@code plugin.yml} or {@code paper-plugin.yml}
 * @param hardDepends dependencies the jar declares as required
 */
public record JarDescriptor(String file, String name, String version, String descriptor, List<String> hardDepends) {

    public JarDescriptor {
        hardDepends = List.copyOf(hardDepends);
    }
}
