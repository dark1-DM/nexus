package dev.nexus.structures;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * The blocks of a structure template: a palette of block data strings and one palette index per cell, stored layer by
 * layer (index = (y * sizeZ + z) * sizeX + x). The file holds nothing but block states, so a template cannot carry
 * container contents, command text or spawner data.
 */
public final class Template {

    public static final String SKIP = "minecraft:structure_void";
    private static final int MAGIC = 0x4E585331; // "NXS1"

    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;
    private final List<String> palette;
    private final int[] cells;

    public Template(int sizeX, int sizeY, int sizeZ, List<String> palette, int[] cells) {
        if (sizeX < 1 || sizeY < 1 || sizeZ < 1) {
            throw new IllegalArgumentException("template size must be positive");
        }
        if (cells.length != sizeX * sizeY * sizeZ) {
            throw new IllegalArgumentException("template has " + cells.length + " cells but its size says " + sizeX * sizeY * sizeZ);
        }
        this.sizeX = sizeX;
        this.sizeY = sizeY;
        this.sizeZ = sizeZ;
        this.palette = List.copyOf(palette);
        this.cells = cells;
    }

    public int sizeX() {
        return sizeX;
    }

    public int sizeY() {
        return sizeY;
    }

    public int sizeZ() {
        return sizeZ;
    }

    public long volume() {
        return (long) sizeX * sizeY * sizeZ;
    }

    public List<String> palette() {
        return palette;
    }

    public int cell(int x, int y, int z) {
        return cells[(y * sizeZ + z) * sizeX + x];
    }

    public int cellAt(int index) {
        return cells[index];
    }

    public String stateAt(int x, int y, int z) {
        return palette.get(cell(x, y, z));
    }

    /** Cells that are not marked as skipped. */
    public int solidCount() {
        boolean[] skip = new boolean[palette.size()];
        for (int i = 0; i < skip.length; i++) {
            skip[i] = SKIP.equals(palette.get(i));
        }
        int n = 0;
        for (int c : cells) {
            if (!skip[c]) {
                n++;
            }
        }
        return n;
    }

    /** Gzip of: magic, size, palette, then (palette index, run length) pairs. */
    public byte[] encode() throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(raw))) {
            out.writeInt(MAGIC);
            out.writeShort(sizeX);
            out.writeShort(sizeY);
            out.writeShort(sizeZ);
            out.writeShort(palette.size());
            for (String p : palette) {
                out.writeUTF(p);
            }
            int i = 0;
            while (i < cells.length) {
                int value = cells[i];
                int run = 1;
                while (i + run < cells.length && cells[i + run] == value) {
                    run++;
                }
                writeVar(out, value);
                writeVar(out, run);
                i += run;
            }
        }
        return raw.toByteArray();
    }

    /**
     * Reads a template. The header is checked against {@code maxVolume} before any cell array is allocated, so a
     * hostile file cannot ask for gigabytes.
     */
    public static Template decode(byte[] data, long maxVolume) throws IOException {
        try (DataInputStream in = new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(data)))) {
            if (in.readInt() != MAGIC) {
                throw new IOException("not a Nexus structure file");
            }
            int sx = in.readUnsignedShort();
            int sy = in.readUnsignedShort();
            int sz = in.readUnsignedShort();
            if (sx < 1 || sy < 1 || sz < 1 || (long) sx * sy * sz > maxVolume) {
                throw new IOException("template size " + sx + "x" + sy + "x" + sz + " is over the limit of " + maxVolume + " blocks");
            }
            int count = in.readUnsignedShort();
            if (count < 1) {
                throw new IOException("template has an empty palette");
            }
            List<String> palette = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                palette.add(in.readUTF());
            }
            int total = sx * sy * sz;
            int[] cells = new int[total];
            int at = 0;
            while (at < total) {
                int value = readVar(in);
                int run = readVar(in);
                if (value < 0 || value >= count || run < 1 || at + run > total) {
                    throw new IOException("template data is damaged");
                }
                java.util.Arrays.fill(cells, at, at + run, value);
                at += run;
            }
            return new Template(sx, sy, sz, palette, cells);
        }
    }

    private static void writeVar(DataOutputStream out, int value) throws IOException {
        while ((value & ~0x7F) != 0) {
            out.writeByte((value & 0x7F) | 0x80);
            value >>>= 7;
        }
        out.writeByte(value);
    }

    private static int readVar(DataInputStream in) throws IOException {
        int result = 0;
        int shift = 0;
        while (true) {
            int b = in.readUnsignedByte();
            result |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return result;
            }
            shift += 7;
            if (shift > 28) {
                throw new IOException("template data is damaged");
            }
        }
    }

    /** Builds a template cell by cell (used by the recorder and by the bundled sample templates). */
    public static final class Builder {
        private final int sx;
        private final int sy;
        private final int sz;
        private final List<String> palette = new ArrayList<>();
        private final Map<String, Integer> index = new HashMap<>();
        private final int[] cells;

        public Builder(int sx, int sy, int sz) {
            this.sx = sx;
            this.sy = sy;
            this.sz = sz;
            this.cells = new int[sx * sy * sz];
            java.util.Arrays.fill(cells, id(SKIP));
        }

        private int id(String state) {
            return index.computeIfAbsent(state, s -> {
                palette.add(s);
                return palette.size() - 1;
            });
        }

        public Builder set(int x, int y, int z, String state) {
            if (x < 0 || y < 0 || z < 0 || x >= sx || y >= sy || z >= sz) {
                return this;
            }
            cells[(y * sz + z) * sx + x] = id(state);
            return this;
        }

        public Builder fill(int x1, int y1, int z1, int x2, int y2, int z2, String state) {
            for (int y = Math.min(y1, y2); y <= Math.max(y1, y2); y++) {
                for (int z = Math.min(z1, z2); z <= Math.max(z1, z2); z++) {
                    for (int x = Math.min(x1, x2); x <= Math.max(x1, x2); x++) {
                        set(x, y, z, state);
                    }
                }
            }
            return this;
        }

        public Template build() {
            return new Template(sx, sy, sz, palette, cells);
        }
    }
}
