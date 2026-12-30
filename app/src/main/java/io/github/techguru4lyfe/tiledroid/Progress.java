package io.github.techguru4lyfe.tiledroid;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Turns the engine's once-a-second report into a timeline: what started when, what runs now and what has taken
 * longest. Time only counts while the phone runs, so a pause does not make a step look slow. No Android classes here.
 */
final class Progress {
    /** Words shown to the user, in this order. */
    static final int RUNNING = 0, STAGE = 1, CPU = 2, DISK = 3, NOW = 4, LONGEST = 5, SCREEN = 6, RESTART = 7, BIOS = 8, LOADER = 9, WINDOWS = 10, UNKNOWN = 11,
            FILE = 12, FOLDERS = 13, WORKING = 14, LOADING = 15, WRITING = 16, IDLE = 17, STUCK = 18, WORDS = 19;
    private static final int KEEP = 400;
    /** Nothing at all happened for this long: say so. */
    private static final long QUIET = 90_000;

    /** What the usual parts of Windows are for; the rest is shown by name only. */
    private static final String[][] PARTS = {
            {"System", "kernel, drivers", "çekirdek, sürücüler"}, {"smss.exe", "session start", "oturum başlatma"}, {"csrss.exe", "core session", "temel oturum"},
            {"wininit.exe", "Windows start-up", "Windows başlangıcı"}, {"winlogon.exe", "sign-in", "oturum açma"}, {"services.exe", "starts services", "servisleri başlatır"},
            {"lsass.exe", "sign-in security", "oturum güvenliği"}, {"svchost.exe", "Windows services", "Windows servisleri"}, {"dwm.exe", "draws the screen", "ekranı çizer"},
            {"TiWorker.exe", "installs Windows parts", "Windows parçası kurar"}, {"TrustedInstaller.exe", "installs Windows parts", "Windows parçası kurar"},
            {"RuntimeBroker.exe", "app permissions", "uygulama izinleri"}, {"SearchIndexer.exe", "search index", "arama dizini"}, {"WerFault.exe", "error report", "hata raporu"}};

    private final String[] w;
    private final Map<String, Long> busy = new LinkedHashMap<>();
    private final List<String> events = new ArrayList<>();
    private final List<String> now = new ArrayList<>();
    private final Map<String, Long> folders = new LinkedHashMap<>();
    private final boolean turkish;
    private DiskMap map;
    private String file = "";
    private long running, stageSince, screenAt, reportAt, read = -1, written, readRate, writeRate, fileAt, activeAt;
    private int load;
    private int stage = -1, resets = -1;
    private String cpu = "";

    Progress(String[] words, boolean tr) { w = words; turkish = tr; }

    /** Arrives a moment after the start; until then reads have no names. */
    synchronized void setMap(DiskMap m) { map = m; }

    private String part(String program) {
        // names are cut to 14 characters by Windows
        for (String[] p : PARTS) if (p[0].equals(program) || p[0].length() > 14 && program.length() == 14 && p[0].startsWith(program)) return program + " (" + p[turkish ? 2 : 1] + ")";
        return program;
    }

    /** The last two steps of a path, which say most. */
    private static String brief(String path) {
        int a = path.lastIndexOf('\\'), b = a > 0 ? path.lastIndexOf('\\', a - 1) : -1;
        return b > 0 ? "…" + path.substring(b) : path;
    }

    private static String folder(String path) {
        int a = path.lastIndexOf('\\');
        return a > 0 ? path.substring(0, a) : "\\";
    }

    private String verdict() {
        if (stage < 0) return w[WORKING];
        if (running - activeAt > QUIET) return w[STUCK] + " " + time(running - activeAt);
        if (readRate > 256 << 10 && readRate >= writeRate) return w[LOADING];
        if (writeRate > 256 << 10) return w[WRITING];
        return load >= 10 ? w[WORKING] : w[IDLE];
    }

    static String time(long ms) {
        long s = ms / 1000;
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    synchronized void pass(long ms) { running += ms; }

    private void event(String s) {
        events.add(time(running) + "  " + s);
        if (events.size() > KEEP) events.remove(0);
    }

    private void stage(int s) {
        // interrupts and the BIOS switch modes all the time; only moving on counts
        if (s <= stage) return;
        stage = s;
        stageSince = running;
        event(w[BIOS + s]);
    }

    /** One report of the engine; see report() in ui/app-screen.c. */
    synchronized void report(String text) {
        long span = Math.max(1, running - reportAt);
        reportAt = running;
        now.clear();
        Map<String, Long> files = new LinkedHashMap<>();
        for (String line : text.split("\n")) {
            String[] p = line.split(" ", 3);
            try {
                switch (p[0]) {
                    case "stage": stage(p[1].equals("kernel") ? 2 : p[1].equals("loader") ? 1 : 0); break;
                    case "resets": {
                        int n = Integer.parseInt(p[1]);
                        if (resets >= 0 && n > resets) { event(w[RESTART]); stage = -1; }
                        resets = n;
                        break;
                    }
                    // a blinking text cursor is not news
                    case "drawn": if (Long.parseLong(p[1]) > 150) screenAt = running; break;
                    case "cpu":
                        cpu = line.substring(4).trim().replace(" ", "% ") + "%";
                        load = 0;
                        for (String c : line.substring(4).trim().split(" ")) load = Math.max(load, Integer.parseInt(c));
                        if (load >= 10) activeAt = running;
                        break;
                    case "read": {
                        String f = map == null ? null : map.file(Long.parseLong(p[1]));
                        if (f != null) files.merge(f, Long.parseLong(p[2]), Long::sum);
                        break;
                    }
                    case "disk": {
                        long r = Long.parseLong(p[1]), o = Long.parseLong(p[2]);
                        if (read >= 0 && r >= read) { readRate = (r - read) * 1000 / span; writeRate = (o - written) * 1000 / span; }
                        if (readRate + writeRate > 16 << 10) activeAt = running;
                        read = r;
                        written = o;
                        break;
                    }
                    case "run": {
                        int share = Integer.parseInt(p[1]);
                        if (p[2].equals("Idle")) break;             // Windows' name for doing nothing
                        Long had = busy.get(p[2]);
                        if (had == null) event(part(p[2]));
                        busy.put(p[2], (had == null ? 0 : had) + span * share / 100);
                        now.add(part(p[2]) + " " + share + "%");
                        break;
                    }
                }
            } catch (NumberFormatException | IndexOutOfBoundsException ignored) { }   // a line this version does not know
        }
        long most = 0;
        for (Map.Entry<String, Long> e : files.entrySet()) {
            // the file system's own tables are read all the time and say nothing
            if (e.getKey().startsWith("\\$")) continue;
            folders.merge(folder(e.getKey()), e.getValue(), Long::sum);
            if (e.getValue() > most) { most = e.getValue(); file = e.getKey(); fileAt = running; }
        }
    }

    private static String rate(long b) { return String.format(Locale.ROOT, "%.1f MB/s", b / 1048576.0); }

    private String longest(int n) {
        List<Map.Entry<String, Long>> l = new ArrayList<>(busy.entrySet());
        l.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < Math.min(n, l.size()); i++) s.append(i == 0 ? "" : ", ").append(l.get(i).getKey()).append(' ').append(time(l.get(i).getValue()));
        return s.toString();
    }

    private String head(int programs) {
        String n = now.isEmpty() ? w[UNKNOWN] : String.join(", ", now.subList(0, Math.min(programs, now.size())));
        return verdict() + "\n\n" + w[RUNNING] + " " + time(running) + "\n"
                + w[STAGE] + " " + (stage < 0 ? "-" : w[BIOS + stage] + " " + time(running - stageSince)) + "\n"
                + w[SCREEN] + " " + time(running - screenAt) + "\n"
                + w[CPU] + " " + cpu + "\n"
                + w[DISK] + " " + rate(readRate) + " / " + rate(writeRate) + "\n"
                + w[FILE] + " " + (file.isEmpty() ? w[UNKNOWN] : brief(file) + (running - fileAt > 3000 ? "  (" + time(running - fileAt) + (turkish ? " önce)" : " ago)") : "")) + "\n"
                + w[NOW] + " " + n + "\n"
                + (busy.isEmpty() ? "" : w[LONGEST] + " " + longest(programs) + "\n");
    }

    /** The panel: the state, then the newest events, newest last. */
    synchronized String panel(int lines) {
        int n = Math.max(0, Math.min(events.size(), lines));
        return head(3) + "\n" + String.join("\n", events.subList(events.size() - n, events.size()));
    }

    /** Everything, for the clipboard. */
    synchronized String all() {
        List<Map.Entry<String, Long>> l = new ArrayList<>(folders.entrySet());
        l.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
        StringBuilder s = new StringBuilder(head(20)).append('\n').append(w[FOLDERS]).append('\n');
        for (Map.Entry<String, Long> e : l.subList(0, Math.min(40, l.size()))) s.append(String.format(Locale.ROOT, "%8.1f MB  %s%n", e.getValue() / 1048576.0, e.getKey()));
        return s.append('\n').append(String.join("\n", events)).append('\n').toString();
    }

    synchronized String store() {
        StringBuilder s = new StringBuilder("time " + running + " " + stage + " " + stageSince + " " + screenAt + "\n");
        for (Map.Entry<String, Long> e : busy.entrySet()) s.append("busy ").append(e.getValue()).append(' ').append(e.getKey()).append('\n');
        for (String e : events) s.append("event ").append(e).append('\n');
        return s.toString();
    }

    synchronized void restore(String text) {
        for (String line : text.split("\n")) try {
            String[] p = line.split(" ", 3);
            if (p[0].equals("busy")) busy.put(p[2], Long.parseLong(p[1]));
            else if (p[0].equals("event")) events.add(line.substring(6));
            else if (p[0].equals("time")) {
                String[] t = line.split(" ");
                running = reportAt = activeAt = Long.parseLong(t[1]);
                stage = Integer.parseInt(t[2]);
                stageSince = Long.parseLong(t[3]);
                screenAt = Long.parseLong(t[4]);
            }
        } catch (NumberFormatException | IndexOutOfBoundsException ignored) { }
    }
}
