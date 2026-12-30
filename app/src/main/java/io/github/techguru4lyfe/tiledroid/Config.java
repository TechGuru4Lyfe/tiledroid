package io.github.techguru4lyfe.tiledroid;

import android.content.Context;
import android.content.SharedPreferences;

/** What the user can change about the virtual phone. */
final class Config {
    static final int[] RAM = {1024, 1536, 2048, 3072}, CORES = {1, 2, 4};
    /** flat tile colours */
    static final int[] COLOURS = {0xff2f6fb5, 0xff2c8a7c, 0xff7a4fa3, 0xffb4483f, 0xffb8741a, 0xff566270};

    private final SharedPreferences p;
    int ram, cores, colour;
    boolean portrait, pad, details;

    Config(Context c) {
        p = c.getSharedPreferences("config", Context.MODE_PRIVATE);
        ram = p.getInt("ram", 1536);
        cores = p.getInt("cores", 2);
        colour = p.getInt("colour", 0);
        portrait = p.getBoolean("portrait", false);
        pad = p.getBoolean("pad", false);
        details = p.getBoolean("details", true);
    }

    void save() {
        p.edit().putInt("ram", ram).putInt("cores", cores).putInt("colour", colour).putBoolean("portrait", portrait).putBoolean("pad", pad).putBoolean("details", details).apply();
    }

    /** A saved phone only continues on exactly the same virtual hardware. */
    String hardware() { return "1/" + ram + "/" + cores + "/" + portrait + "/" + pad; }

    int accent() { return COLOURS[Math.floorMod(colour, COLOURS.length)]; }
}
