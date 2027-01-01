package io.github.techguru4lyfe.tiledroid;

import android.content.Context;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** The disk the user added (never written to), the overlay with all changes, and the saved phone inside that overlay. */
final class Disk {
    interface Progress { void at(long bytes); }
    static final class BadDisk extends IOException { final int text; BadDisk(int t) { super("disk"); text = t; } }

    final File dir, base, overlay, saved, picture, progress, hot, hotBefore;

    Disk(Context c) { this(new File(c.getFilesDir(), "vm")); }

    Disk(File d) {
        dir = d;
        dir.mkdirs();
        base = new File(dir, "flash.vhd");
        overlay = new File(dir, "changes.qcow2");
        saved = new File(dir, "saved");
        picture = new File(dir, "last.png");
        progress = new File(dir, "progress.txt");
        hot = new File(dir, "screen.hot");
        hotBefore = new File(dir, "hot-before.txt");
    }

    boolean ready() { return base.exists(); }

    /** Copies a .vhd, or the first .vhd found in a .zip. */
    void add(InputStream raw, Progress p) throws IOException {
        File part = new File(dir, "flash.part");
        try (BufferedInputStream in = new BufferedInputStream(raw, 1 << 18)) {
            in.mark(8);
            byte[] head = new byte[4];
            int got = 0;
            for (int n; got < 4 && (n = in.read(head, got, 4 - got)) > 0; ) got += n;
            in.reset();
            InputStream from = in;
            if (head[0] == 'P' && head[1] == 'K') {
                ZipInputStream z = new ZipInputStream(in);
                ZipEntry e;
                do e = z.getNextEntry(); while (e != null && !e.getName().toLowerCase(Locale.ROOT).endsWith(".vhd"));
                if (e == null) throw new BadDisk(R.string.bad_disk);
                from = z;
            }
            byte[] buf = new byte[1 << 18];
            long done = 0;
            try (FileOutputStream out = new FileOutputStream(part)) {
                for (int n; (n = from.read(buf)) > 0; ) { out.write(buf, 0, n); done += n; p.at(done); }
                out.getFD().sync();
            }
            check(part);
            reset();
            base.delete();
            if (!part.renameTo(base)) throw new IOException("rename");
        } finally { part.delete(); }
    }

    /** Every VHD ends with a 512-byte footer; growing ones also start with a copy of it. */
    static void check(File f) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            if (r.length() < 2048) throw new BadDisk(R.string.bad_disk);
            boolean start = footer(r, 0), end = footer(r, r.length() - 512) || footer(r, r.length() - 511);
            if (!end) throw new BadDisk(start ? R.string.short_disk : R.string.bad_disk);
        }
    }

    private static boolean footer(RandomAccessFile r, long at) throws IOException {
        byte[] b = new byte[8];
        r.seek(at);
        r.readFully(b);
        return new String(b, StandardCharsets.US_ASCII).equals("conectix");
    }

    void reset() {
        overlay.delete();
        saved.delete();
        picture.delete();
        progress.delete();
        hot.delete();
        hotBefore.delete();
    }

    /** Called before the engine starts: its next count must not replace the last one. */
    void keepHot() { if (hot.length() > 0) hot.renameTo(hotBefore); }

    /** Where Windows spent its time, as the engine wrote it; see ui/app-hot.c. */
    String hotText() {
        StringBuilder s = new StringBuilder();
        for (File f : new File[]{hot, hotBefore}) try {
            if (f.exists()) s.append(f == hot ? "\nhot, this run\n" : "\nhot, run before\n").append(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        } catch (IOException ignored) { }
        return s.toString();
    }

    boolean hasSaved(Config c) {
        try { return overlay.exists() && saved.exists() && new String(Files.readAllBytes(saved.toPath()), StandardCharsets.UTF_8).equals(c.hardware()); }
        catch (IOException e) { return false; }
    }

    void markSaved(Config c) throws IOException { Files.write(saved.toPath(), c.hardware().getBytes(StandardCharsets.UTF_8)); }

    /** Makes the overlay on first start, and drops a saved phone that will not be continued, to get its space back. */
    void prepare(String img, boolean resume) throws IOException, InterruptedException {
        if (!overlay.exists()) {
            File t = new File(dir, "new.qcow2");
            run(img, "create", "-q", "-f", "qcow2", "-F", "vpc", "-b", base.getPath(), t.getPath());
            if (!t.renameTo(overlay)) throw new IOException("rename");
        } else if (!resume && saved.exists()) {
            run(img, "snapshot", "-d", "phone", overlay.getPath());
            saved.delete();
            picture.delete();
        }
    }

    private void run(String... a) throws IOException, InterruptedException {
        File log = new File(dir, "img.log");
        Process p = new ProcessBuilder(List.of(a)).redirectErrorStream(true).redirectOutput(log).start();
        if (p.waitFor() != 0) throw new IOException(new String(Files.readAllBytes(log.toPath()), StandardCharsets.UTF_8).trim());
    }
}
