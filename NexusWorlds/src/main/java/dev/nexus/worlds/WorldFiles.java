package dev.nexus.worlds;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** Zip backups and guarded deletion of world folders. None of this touches the Bukkit API, so it may run off the main thread. */
public final class WorldFiles {

    private static final String LOCK = "session.lock";

    private WorldFiles() {
    }

    /**
     * Writes {@code folder} into {@code zip} and reads the archive back to check it. The write goes to a temporary file that
     * is renamed only when the check passes, so a half-written backup never looks like a good one.
     *
     * @return the number of files stored
     */
    public static int backup(Path folder, Path zip) throws IOException {
        if (!Files.isDirectory(folder)) {
            throw new IOException("world folder does not exist");
        }
        Files.createDirectories(zip.getParent());
        Path tmp = zip.resolveSibling(zip.getFileName() + ".part");
        int expected;
        try {
            expected = writeZip(folder, tmp);
            int found = countEntries(tmp);
            if (found != expected) {
                throw new IOException("backup check failed: wrote " + expected + " files, found " + found);
            }
            Files.move(tmp, zip, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(tmp);
            throw e;
        }
        return expected;
    }

    private static int writeZip(Path folder, Path zip) throws IOException {
        AtomicInteger count = new AtomicInteger();
        try (OutputStream out = Files.newOutputStream(zip); ZipOutputStream zos = new ZipOutputStream(out)) {
            Files.walkFileTree(folder, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    if (attrs.isSymbolicLink() || file.getFileName().toString().equals(LOCK)) {
                        return FileVisitResult.CONTINUE;
                    }
                    zos.putNextEntry(new ZipEntry(folder.relativize(file).toString().replace('\\', '/')));
                    try (InputStream in = Files.newInputStream(file)) {
                        in.transferTo(zos);
                    }
                    zos.closeEntry();
                    count.incrementAndGet();
                    return FileVisitResult.CONTINUE;
                }
            });
        }
        return count.get();
    }

    private static int countEntries(Path zip) throws IOException {
        int n = 0;
        try (ZipFile zf = new ZipFile(zip.toFile())) {
            var entries = zf.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                if (!e.isDirectory()) {
                    try (InputStream in = zf.getInputStream(e)) {
                        in.transferTo(OutputStream.nullOutputStream()); // reading all of it checks the CRC
                    }
                    n++;
                }
            }
        }
        return n;
    }

    /**
     * Deletes {@code root/name}, but only if the name is a plain world name, the folder sits directly in {@code root}
     * and is not a link. Returns true when nothing is left.
     */
    public static boolean deleteWorldFolder(Path root, String name) {
        if (name == null || !WorldSpec.NAME.matcher(name).matches()) {
            return false;
        }
        Path normalRoot = root.toAbsolutePath().normalize();
        Path folder = normalRoot.resolve(name).normalize();
        if (!normalRoot.equals(folder.getParent()) || Files.isSymbolicLink(folder)) {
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

    /** Backup files of one world, newest first. File names are {@code <world>-<yyyyMMdd-HHmmss>.zip}. */
    public static List<Path> backupsOf(Path dir, String world) {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(dir)) {
            List<Path> out = new ArrayList<>(s.filter(p -> {
                String n = p.getFileName().toString();
                return n.startsWith(world + "-") && n.endsWith(".zip") && n.length() == world.length() + 1 + 15 + 4;
            }).toList());
            out.sort(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed());
            return out;
        } catch (IOException e) {
            return List.of();
        }
    }

    /** Deletes all but the newest {@code keep} backups of a world. */
    public static void prune(Path dir, String world, int keep) {
        List<Path> all = backupsOf(dir, world);
        for (int i = Math.max(1, keep); i < all.size(); i++) {
            try {
                Files.deleteIfExists(all.get(i));
            } catch (IOException ignored) {
                // an old backup that stays is harmless
            }
        }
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
            // advisory
        }
        return total[0];
    }
}
