package dev.playeranimatronics;

/** How the animatronic appears: skin (username, "" = performer's own), floating name, nametag visibility, size. */
record Look(String skin, String name, boolean hideName, double scale) {

    static final double MIN_SCALE = 0.0625, MAX_SCALE = 16.0;

    static double clampScale(double s) { return Math.max(MIN_SCALE, Math.min(MAX_SCALE, s)); }
}
