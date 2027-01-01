package io.github.techguru4lyfe.tiledroid;

import android.content.Context;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Starts QEMU as a small PC with the phone's disk and talks to it: picture by shared memory, touch and control by sockets. */
final class Engine {
    /** Linux key codes */
    static final int ESC = 1, F2 = 60, F3 = 61, F9 = 67, F10 = 68, F12 = 88, WIN = 125;
    private static final int HEADER = 4096, MAGIC = 0x31425846, MAX_PIXELS = 2048 * 2048;

    final Config config;
    final Disk disk;
    private final String bin, tmp;
    private final File rom;
    private final ExecutorService out = Executors.newSingleThreadExecutor();
    private final StringBuilder replies = new StringBuilder();
    private Process process;
    private LocalSocket touch, control;
    private OutputStream touchOut, controlOut;
    private ByteBuffer map;
    private int seq = -1, torn;
    private volatile boolean stopped, paused;
    volatile boolean started, resumed;
    private int textSeq = -1;

    Engine(Context c, Config cfg, Disk d) {
        config = cfg;
        disk = d;
        bin = c.getApplicationInfo().nativeLibraryDir;
        tmp = c.getCacheDir().getPath();
        rom = new File(c.getFilesDir(), "rom");
    }

    static List<String> arguments(String bin, File rom, Disk d, Config c, File shm, File ts, File cs, boolean resume) {
        List<String> a = new ArrayList<>();
        Collections.addAll(a, bin + "/libqemu.so", "-L", rom.getPath(), "-M", "q35,usb=on", "-cpu", "core2duo,-lm",
                "-smp", String.valueOf(c.cores), "-m", String.valueOf(c.ram), "-accel", "tcg,thread=multi,tb-size=512",
                "-nodefaults", "-display", "none",
                // the disk dates from August 2016 and expects a clock near that
                "-rtc", "base=2016-08-16",
                "-global", "ICH9-LPC.disable_s3=1", "-global", "ICH9-LPC.disable_s4=1",
                "-device", "VGA,vgamem_mb=16" + (c.portrait ? ",xres=720,yres=1280,romfile=" + rom + "/vgabios-upright.bin" : ""));
        if (!c.pad) Collections.addAll(a, "-device", "usb-tablet");
        Collections.addAll(a, "-chardev", "socket,id=touch,server=on,wait=off,path=" + ts, "-device", "app-screen,shm=" + shm + ",chardev=touch",
                "-chardev", "socket,id=ctl,server=on,wait=off,path=" + cs, "-mon", "chardev=ctl,mode=readline",
                "-drive", "if=none,id=disk,format=qcow2,cache=unsafe,discard=unmap,file=" + d.overlay, "-device", "ide-hd,drive=disk,bus=ide.0");
        // cache=unsafe: do not wait for the storage after every small write. Android still has the data if the
        // app is closed or killed; only a phone that loses power could lose the last writes. save() syncs.
        if (resume) Collections.addAll(a, "-loadvm", "phone");
        return a;
    }

    void start(Context c) throws IOException, InterruptedException {
        rom.mkdirs();
        for (String n : new String[]{"bios-256k.bin", "vgabios-stdvga.bin", "kvmvapic.bin"})
            try (InputStream in = c.getAssets().open("rom/" + n); FileOutputStream o = new FileOutputStream(new File(rom, n))) {
                byte[] b = new byte[1 << 16];
                for (int n2; (n2 = in.read(b)) > 0; ) o.write(b, 0, n2);
            }
        Files.write(new File(rom, "vgabios-upright.bin").toPath(), upright(Files.readAllBytes(new File(rom, "vgabios-stdvga.bin").toPath()), 720, 1280));

        boolean resume = disk.hasSaved(config);
        resumed = resume;
        disk.prepare(bin + "/libqemuimg.so", resume);
        File shm = new File(disk.dir, "screen"), ts = new File(disk.dir, "t.sock"), cs = new File(disk.dir, "c.sock");
        for (File f : new File[]{shm, ts, cs}) f.delete();
        disk.keepHot();
        ProcessBuilder b = new ProcessBuilder(arguments(bin, rom, disk, config, shm, ts, cs, resume)).redirectErrorStream(true).redirectOutput(new File(disk.dir, "engine.log"));
        b.environment().put("TMPDIR", tmp);
        process = b.start();
        touch = connect(ts);
        control = connect(cs);
        touchOut = touch.getOutputStream();
        controlOut = control.getOutputStream();
        listen(control.getInputStream());
        // The sockets open before the virtual hardware exists, so wait for the first answer.
        // A saved phone is read back before that, which can take a while.
        prompt(1, 180);
        try (RandomAccessFile f = new RandomAccessFile(shm, "r")) {
            map = f.getChannel().map(FileChannel.MapMode.READ_ONLY, 0, HEADER + MAX_PIXELS * 4L).order(ByteOrder.LITTLE_ENDIAN);
        }
        if (map.getInt(0) != MAGIC) throw new IOException(log());
        started = true;
        if (stopped) process.destroy(); else if (paused) command("stop");
    }

    /** The standard video BIOS with its middle-sized modes turned upright, so that a guest picking "1024 × 768" gets w × h. */
    static byte[] upright(byte[] rom, int w, int h) {
        byte[] b = rom.clone();
        int[][] sizes = {{800, 600}, {1024, 768}, {1280, 768}};
        for (int i = 3; i + 7 < b.length; i++)
            for (int[] s : sizes)
                if (u16(b, i) == s[0] && u16(b, i + 2) == s[1] && (b[i - 2] == 4 || b[i - 2] == 6) && b[i + 5] == 8 && b[i + 6] == 16) {
                    b[i] = (byte) w; b[i + 1] = (byte) (w >> 8); b[i + 2] = (byte) h; b[i + 3] = (byte) (h >> 8);
                }
        int sum = 0;
        for (byte x : b) sum += x;
        b[b.length - 1] -= (byte) sum;      // the BIOS only runs a ROM whose bytes add up to 0
        return b;
    }

    private static int u16(byte[] b, int i) { return b[i] & 255 | (b[i + 1] & 255) << 8; }

    private LocalSocket connect(File f) throws IOException, InterruptedException {
        for (int i = 0; ; i++) {
            if (!process.isAlive()) throw new IOException(log());
            LocalSocket s = new LocalSocket();
            try { s.connect(new LocalSocketAddress(f.getPath(), LocalSocketAddress.Namespace.FILESYSTEM)); return s; }
            catch (IOException e) { s.close(); if (i > 900) throw e; Thread.sleep(100); }
        }
    }

    private void listen(InputStream in) {
        Thread t = new Thread(() -> {
            byte[] x = new byte[4096];
            try {
                for (int n; (n = in.read(x)) > 0; ) synchronized (replies) { replies.append(new String(x, 0, n, StandardCharsets.ISO_8859_1)); replies.notifyAll(); }
            } catch (IOException ignored) { }
            synchronized (replies) { replies.append("\0"); replies.notifyAll(); }
        }, "monitor");
        t.setDaemon(true);
        t.start();
    }

    private static int prompts(CharSequence s) { return s.toString().split("\\(qemu\\) ", -1).length - 1; }

    /** Waits until the engine has asked for a command n times since the last clear; returns all it said. */
    private String prompt(int n, int seconds) throws IOException, InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        synchronized (replies) {
            while (prompts(replies) < n) {
                long left = TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime());
                if (left <= 0) throw new IOException("timeout");
                if (replies.indexOf("\0") >= 0 || !process.isAlive()) throw new IOException(log());
                replies.wait(Math.min(left, 1000));
            }
            return replies.toString();
        }
    }

    /** Why the engine ended, and the last of its own messages, for error dialogs. */
    String log() {
        String s = "";
        try {
            s = new String(Files.readAllBytes(new File(disk.dir, "engine.log").toPath()), StandardCharsets.UTF_8)
                    .replaceAll("(?m)^.*'-mon' is deprecated.*$", "").trim();
        } catch (IOException ignored) { }
        return (ending() + "\n" + s.substring(Math.max(0, s.length() - 400))).trim();
    }

    private String ending() {
        try {
            if (process == null || !process.waitFor(2, TimeUnit.SECONDS)) return "";
            int c = process.exitValue();
            // Android reports a process killed by a signal as 128 + its number
            return c == 0 ? "The phone switched itself off." : c > 128 ? "The engine crashed (signal " + (c - 128) + ")." : "The engine stopped (code " + c + ").";
        } catch (InterruptedException e) { return ""; }
    }

    boolean alive() { return process != null && process.isAlive(); }

    int width() { return map == null ? 0 : map.getInt(4); }
    int height() { return map == null ? 0 : map.getInt(8); }

    /** Copies the newest frame; false when nothing changed or it is being written right now. */
    boolean frame(ByteBuffer to, int w, int h) {
        ByteBuffer m = map;
        if (m == null) return false;
        int s = m.getInt(16);
        // a very busy screen is shown half drawn rather than not at all
        if (s == seq || (s & 1) != 0 && ++torn < 8) return false;
        ByteBuffer src = m.duplicate();
        src.position(HEADER).limit(HEADER + w * h * 4);
        to.clear();
        to.put(src);
        to.flip();
        if (m.getInt(4) != w || m.getInt(8) != h) return false;
        if (m.getInt(16) != s && ++torn < 8) return false;
        torn = 0;
        seq = s;
        return true;
    }

    /** The engine's newest progress report, or null when there is none since the last call. */
    String news() {
        ByteBuffer m = map;
        if (m == null) return null;
        int s = m.getInt(1020);
        if (s == textSeq || (s & 1) != 0) return null;
        ByteBuffer d = m.duplicate();
        byte[] b = new byte[3072];
        d.position(1024);
        d.get(b);
        if (m.getInt(1020) != s) return null;
        textSeq = s;
        int n = 0;
        while (n < b.length && b[n] != 0) n++;
        return new String(b, 0, n, StandardCharsets.ISO_8859_1);
    }

    /* touch packets: kind, button, a (16 bit), b (16 bit), 2 spare bytes; places run from 0 to 0x7fff */
    void down(int x, int y) { packet(1, x, y); }
    void click() { packet(1, 0, 0xffff); }
    void move(int x, int y) { packet(2, x, y); }
    void up() { packet(3, 0, 0); }
    void key(int code, boolean down) { packet(4, code, down ? 1 : 0); }
    void shift(int dx, int dy) { packet(5, dx, dy); }

    /** The emulator's phone buttons are Windows-key shortcuts. */
    void button(int code, boolean down) {
        if (down) { key(WIN, true); key(code, true); } else { key(code, false); key(WIN, false); }
    }

    private void packet(int kind, int a, int b) {
        byte[] p = {(byte) kind, 0, (byte) a, (byte) (a >> 8), (byte) b, (byte) (b >> 8), 0, 0};
        send(() -> { if (touchOut != null) touchOut.write(p); });
    }

    private interface Io { void run() throws IOException; }

    private void send(Io io) {
        if (!out.isShutdown()) out.execute(() -> { try { io.run(); } catch (IOException ignored) { } });
    }

    private void command(String s) {
        send(() -> { if (controlOut != null) { controlOut.write((s + "\n").getBytes(StandardCharsets.US_ASCII)); controlOut.flush(); } });
    }

    /** A paused phone uses no processor time, so Android leaves it alone while the app is in the background. */
    void pause(boolean p) {
        if (paused == p) return;
        paused = p;
        if (started) command(p ? "stop" : "cont");
    }

    /** Writes memory and disk state into the overlay. The phone stands still meanwhile. */
    void save() throws IOException, InterruptedException {
        paused = true;
        command("stop");
        Thread.sleep(300);
        synchronized (replies) { replies.setLength(0); }
        command("savevm phone");
        String r = prompt(1, 600);
        int e = r.indexOf("Error:");
        if (e >= 0) throw new IOException(r.substring(e, Math.max(e, r.indexOf('\n', e))).trim());
        try (RandomAccessFile f = new RandomAccessFile(disk.overlay, "rw")) { f.getFD().sync(); }
        disk.markSaved(config);
    }

    void stop() {
        stopped = true;
        command("quit");
        Process p = process;
        out.shutdown();
        if (p != null) new Thread(() -> {
            try { if (!p.waitFor(5, TimeUnit.SECONDS)) p.destroy(); } catch (InterruptedException ignored) { }
        }).start();
    }

    /** Only one engine may hold the disk. */
    void awaitEnd() throws InterruptedException { if (process != null && !process.waitFor(8, TimeUnit.SECONDS)) process.destroyForcibly().waitFor(); }
}
