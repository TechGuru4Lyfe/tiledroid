package io.github.techguru4lyfe.tiledroid;

import java.io.Closeable;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Knows which file each part of the disk belongs to, so that "reads sector 123456" becomes a file name.
 * Built once from the disk the user added: partition table, then the file table of each NTFS partition.
 * Files that Windows wrote later are not in it. No Android classes here.
 */
final class DiskMap {
    private static final int SECTOR = 512, FILE = 0x454c4946;

    private long[] from = new long[1 << 14], to = new long[1 << 14];
    private int[] owner = new int[1 << 14];
    private int extents;
    private final List<String> names = new ArrayList<>();
    private Integer[] order;

    /* ---- the VHD: a growing one keeps 2 MB blocks and a table of where they are ---- */
    static final class Vhd implements Closeable {
        private final RandomAccessFile f;
        private int[] table;
        private long block, map;
        final long size;

        Vhd(File file) throws IOException {
            f = new RandomAccessFile(file, "r");
            ByteBuffer foot = raw(f.length() - SECTOR, SECTOR);
            if (foot.getLong(0) != 0x636f6e6563746978L) foot = raw(0, SECTOR);
            size = foot.getLong(48);
            if (foot.getInt(60) == 3) {
                ByteBuffer h = raw(foot.getLong(16), 1024);
                block = h.getInt(32) & 0xffffffffL;
                int n = h.getInt(28);
                if (block < SECTOR || n < 0 || n > 1 << 22) throw new IOException("VHD");
                map = (block / SECTOR / 8 + SECTOR - 1) / SECTOR * SECTOR;
                table = new int[n];
                raw(h.getLong(16), n * 4).asIntBuffer().get(table);
            } else if (foot.getInt(60) != 2) throw new IOException("VHD");
        }

        private ByteBuffer raw(long at, int n) throws IOException {
            byte[] b = new byte[n];
            f.seek(at);
            f.readFully(b);
            return ByteBuffer.wrap(b);
        }

        void read(long at, byte[] b, int off, int n) throws IOException {
            if (at < 0 || at + n > size) throw new EOFException();
            while (n > 0) {
                int part = n;
                long place = at;
                if (table != null) {
                    long in = at % block;
                    part = (int) Math.min(n, block - in);
                    long k = at / block;
                    int s = k < table.length ? table[(int) k] : -1;
                    place = s == -1 ? -1 : (s & 0xffffffffL) * SECTOR + map + in;
                }
                if (place < 0) Arrays.fill(b, off, off + part, (byte) 0);
                else { f.seek(place); f.readFully(b, off, part); }
                at += part; off += part; n -= part;
            }
        }

        ByteBuffer get(long at, int n) throws IOException {
            byte[] b = new byte[n];
            read(at, b, 0, n);
            return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        }

        @Override public void close() throws IOException { f.close(); }
    }

    static DiskMap build(File vhd) throws IOException {
        DiskMap m = new DiskMap();
        try (Vhd d = new Vhd(vhd)) {
            for (long at : partitions(d))
                try { m.ntfs(d, at); } catch (IOException | RuntimeException ignored) { }   // a damaged or foreign partition
        }
        m.order = new Integer[m.extents];
        for (int i = 0; i < m.extents; i++) m.order[i] = i;
        Arrays.sort(m.order, (a, b) -> Long.compare(m.from[a], m.from[b]));
        long[] f = new long[m.extents], t = new long[m.extents];
        int[] o = new int[m.extents];
        for (int i = 0; i < m.extents; i++) { f[i] = m.from[m.order[i]]; t[i] = m.to[m.order[i]]; o[i] = m.owner[m.order[i]]; }
        m.from = f; m.to = t; m.owner = o; m.order = null;
        return m;
    }

    private static List<Long> partitions(Vhd d) throws IOException {
        List<Long> l = new ArrayList<>();
        ByteBuffer g = d.get(SECTOR, SECTOR);
        if (g.getLong(0) == 0x5452415020494645L) {                  // "EFI PART"
            long at = g.getLong(72) * SECTOR;
            int n = Math.min(g.getInt(80), 256), size = g.getInt(84);
            if (size < 128 || size > 4096) return l;
            ByteBuffer t = d.get(at, n * size);
            for (int i = 0; i < n; i++) if (t.getLong(i * size) != 0) l.add(t.getLong(i * size + 32) * SECTOR);
        } else {
            ByteBuffer t = d.get(0, SECTOR);
            for (int i = 0; i < 4; i++) if (t.get(446 + 16 * i + 4) != 0) l.add((t.getInt(446 + 16 * i + 8) & 0xffffffffL) * SECTOR);
        }
        return l;
    }

    /* ---- NTFS ---- */
    private interface Run { void at(long cluster, long count); }

    /** The list of places of a stream: count and signed step, each with its own length. */
    private static void runs(ByteBuffer b, int at, int end, Run r) {
        long lcn = 0;
        while (at < end && b.get(at) != 0) {
            int h = b.get(at++) & 255, nl = h & 15, no = h >> 4;
            if (nl == 0 || nl > 8 || no > 8 || at + nl + no > end) return;
            long n = 0, step = 0;
            for (int i = 0; i < nl; i++) n |= (b.get(at + i) & 255L) << 8 * i;
            for (int i = 0; i < no; i++) step |= (i == no - 1 ? (long) b.get(at + nl + i) : b.get(at + nl + i) & 255L) << 8 * i;
            at += nl + no;
            if (n <= 0) return;
            if (no != 0) { lcn += step; if (lcn >= 0) r.at(lcn, n); }     // no place: a hole
        }
    }

    /** Puts back the last two bytes of each sector, which NTFS replaces to notice torn writes. */
    private static boolean repair(ByteBuffer b, int at, int size) {
        if (b.getInt(at) != FILE) return false;
        int list = b.getShort(at + 4) & 0xffff, n = b.getShort(at + 6) & 0xffff;
        if (n < 2 || (n - 1) * SECTOR > size || list + 2 * n > SECTOR) return false;
        for (int i = 1; i < n; i++) {
            int e = at + i * SECTOR - 2;
            if (b.getShort(e) != b.getShort(at + list)) return false;
            b.putShort(e, b.getShort(at + list + 2 * i));
        }
        return true;
    }

    private void ntfs(Vhd d, long base) throws IOException {
        ByteBuffer b = d.get(base, SECTOR);
        if (b.getLong(3) != 0x202020205346544eL) return;            // "NTFS    "
        int sector = b.getShort(11) & 0xffff, per = b.get(13);
        long cluster = (per > 0 ? per : 1L << -per) * sector;
        int rs = b.get(64), size = (int) (rs > 0 ? rs * cluster : 1L << -rs);
        if (cluster < SECTOR || cluster > 1 << 21 || size < 1024 || size > 1 << 16) return;

        ByteBuffer first = d.get(base + b.getLong(48) * cluster, size);
        if (!repair(first, 0, size)) return;
        List<long[]> table = new ArrayList<>();
        attributes(first, 0, size, (type, at, len) -> {
            if (type == 0x80 && first.get(at + 8) != 0 && first.get(at + 9) == 0)
                runs(first, at + (first.getShort(at + 32) & 0xffff), at + len, (c, n) -> table.add(new long[]{base + c * cluster, n * cluster}));
        });

        Map<Integer, String> name = new HashMap<>();
        Map<Integer, Integer> parent = new HashMap<>(), id = new HashMap<>();
        int start = names.size(), record = 0, piece = Math.max(size, 1 << 20) / size * size;
        for (long[] t : table) for (long o = 0; o + size <= t[1]; o += piece) {
            int n = (int) Math.min(piece, t[1] - o) / size * size;
            ByteBuffer r = d.get(t[0] + o, n);
            for (int p = 0; p < n; p += size, record++) {
                if (!repair(r, p, size) || (r.getShort(p + 22) & 1) == 0) continue;
                // a large file continues in further records that point back to its first
                int own = (int) (r.getLong(p + 32) & 0xffffffffL), file = own != 0 ? own : record, q = p;
                boolean[] good = {false};
                attributes(r, p, size, (type, at, len) -> {
                    if (type == 0x30 && r.get(at + 8) == 0) {
                        int c = at + (r.getShort(at + 20) & 0xffff), l = r.get(c + 64) & 255, space = r.get(c + 65);
                        if (good[0] || c + 66 + 2 * l > q + size) return;
                        name.put(file, new String(r.array(), c + 66, 2 * l, StandardCharsets.UTF_16LE));
                        parent.put(file, (int) (r.getLong(c) & 0xffffffffL));
                        good[0] = space != 2;                       // 2 is the short DOS name, used only without a better one
                    } else if ((type == 0x80 || type == 0xa0) && r.get(at + 8) != 0) {
                        int k = id.computeIfAbsent(file, x -> { names.add(String.valueOf(x)); return names.size() - 1; });
                        runs(r, at + (r.getShort(at + 32) & 0xffff), at + len, (c, m) -> add(base + c * cluster, m * cluster, k));
                    }
                });
            }
        }
        for (Map.Entry<Integer, Integer> e : id.entrySet()) names.set(e.getValue(), path(e.getKey(), name, parent));
    }

    private interface Attribute { void at(int type, int at, int length); }

    private static void attributes(ByteBuffer b, int p, int size, Attribute a) {
        int at = p + (b.getShort(p + 20) & 0xffff), end = p + size;
        while (at + 24 <= end) {
            int type = b.getInt(at), len = b.getInt(at + 4);
            if (type == -1 || len < 24 || at + len > end) return;
            a.at(type, at, len);
            at += len;
        }
    }

    private static String path(int file, Map<Integer, String> name, Map<Integer, Integer> parent) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 40 && file != 5; i++) {                 // 5 is the root folder
            String n = name.get(file);
            if (n == null) break;
            s.insert(0, "\\" + n);
            Integer p = parent.get(file);
            if (p == null) break;
            file = p;
        }
        return s.length() == 0 ? "\\" : s.toString();
    }

    private void add(long at, long n, int file) {
        if (extents == from.length) {
            from = Arrays.copyOf(from, extents * 2);
            to = Arrays.copyOf(to, extents * 2);
            owner = Arrays.copyOf(owner, extents * 2);
        }
        from[extents] = at; to[extents] = at + n; owner[extents++] = file;
    }

    /** The file at this place, or null. */
    String file(long at) {
        int i = Arrays.binarySearch(from, at);
        if (i < 0) i = -i - 2;
        return i >= 0 && at < to[i] ? names.get(owner[i]) : null;
    }

    int files() { return names.size(); }
}
