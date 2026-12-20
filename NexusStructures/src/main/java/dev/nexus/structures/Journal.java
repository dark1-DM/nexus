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

/** What the world looked like before one slice of a placement: absolute block coordinates and the old block data. */
public final class Journal {

    public record Entry(int x, int y, int z, String state) {
    }

    private Journal() {
    }

    public static byte[] encode(List<Entry> entries) throws IOException {
        Map<String, Integer> palette = new HashMap<>();
        List<String> list = new ArrayList<>();
        for (Entry e : entries) {
            palette.computeIfAbsent(e.state(), s -> {
                list.add(s);
                return list.size() - 1;
            });
        }
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(raw))) {
            out.writeInt(list.size());
            for (String s : list) {
                out.writeUTF(s);
            }
            out.writeInt(entries.size());
            for (Entry e : entries) {
                out.writeInt(e.x());
                out.writeInt(e.y());
                out.writeInt(e.z());
                out.writeShort(palette.get(e.state()));
            }
        }
        return raw.toByteArray();
    }

    public static List<Entry> decode(byte[] data) throws IOException {
        try (DataInputStream in = new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(data)))) {
            int count = in.readInt();
            if (count < 0 || count > 65535) {
                throw new IOException("journal palette is damaged");
            }
            List<String> palette = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                palette.add(in.readUTF());
            }
            int n = in.readInt();
            if (n < 0) {
                throw new IOException("journal is damaged");
            }
            List<Entry> out = new ArrayList<>(Math.min(n, 1 << 16));
            for (int i = 0; i < n; i++) {
                int x = in.readInt();
                int y = in.readInt();
                int z = in.readInt();
                int p = in.readUnsignedShort();
                if (p >= palette.size()) {
                    throw new IOException("journal is damaged");
                }
                out.add(new Entry(x, y, z, palette.get(p)));
            }
            return out;
        }
    }
}
