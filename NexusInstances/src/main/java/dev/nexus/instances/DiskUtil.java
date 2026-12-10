package dev.nexus.instances;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Set;
import java.util.regex.Pattern;

/** Folder helpers for instance worlds. Deleting goes only through {@link #deleteInstanceFolder}, which checks the name and the parent first. */
public final class DiskUtil {

    /** World folder names the plugin creates: prefix, then lowercase letters and digits. */
    public static boolean isInstanceName(String prefix, String name) {
        return name != null && Pattern.matches(Pattern.quote(prefix) + "[a-z0-9]{4,32}", name);
    }

    /** Copies a template folder, skipping per-world state that must not be shared (uid.dat, session.lock). Returns the bytes copied. */
    public static long copyTemplate(Path from, Path to) throws IOException {
        long[] bytes = {0};
        Set<String> skip = Set.of("uid.dat", "session.lock");
        Files.walkFileTree(from, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                Files.createDirectories(to.resolve(from.relativize(dir).toString()));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (attrs.isSymbolicLink() || skip.contains(file.getFileName().toString())) {
                    return FileVisitResult.CONTINUE; // never follow links out of the template
                }
                Files.copy(file, to.resolve(from.relativize(file).toString()), StandardCopyOption.REPLACE_EXISTING);
                bytes[0] += attrs.size();
                return FileVisitResult.CONTINUE;
            }
        });
        return bytes[0];
    }

    public static long sizeOf(Path folder) {
        if (!Files.isDirectory(folder)) {
            return 0;
        }
        long[] total = {0};
        try {
            Files.walkFileTree(folder, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    total[0] += attrs.size();
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ignored) {
            // size is advisory
        }
        return total[0];
    }

    /**
     * Deletes {@code container/name} if the name is an instance name and the folder really sits directly in the container
     * (no path tricks, not a link). Returns true when nothing is left.
     */
    public static boolean deleteInstanceFolder(Path container, String prefix, String name) {
        if (!isInstanceName(prefix, name)) {
            return false;
        }
        Path folder = container.resolve(name).normalize();
        if (!folder.getParent().equals(container.normalize()) || Files.isSymbolicLink(folder)) {
            return false;
        }
        if (!Files.exists(folder)) {
            return true;
        }
        try {
            Files.walkFileTree(folder, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.delete(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException e) throws IOException {
                    Files.delete(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
            return true;
        } catch (IOException e) {
            return !Files.exists(folder);
        }
    }
}
