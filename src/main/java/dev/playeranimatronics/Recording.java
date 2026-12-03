package dev.playeranimatronics;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** One performance: a frame per server tick, positions stored relative to the start. */
final class Recording {

    static final int MAGIC = 0x50455246; // "PERF"
    static final int VERSION = 3; // v2: skin + name; v3: hide-name, scale, block events (v1/v2 still readable)

    // frame flag bits
    static final byte SWING_MAIN = 1, SWING_OFF = 2;
    // block event kinds
    static final byte PLACE = 1, BREAK = 2, TOGGLE = 3;

    /** A block action at server tick {@code tick} (index of the next frame), at absolute block coords. */
    record BlockEvent(int tick, byte kind, int x, int y, int z, String data) {}
    // equipment slots in Frame.items
    static final int MAIN = 0, OFF = 1, HEAD = 2, CHEST = 3, LEGS = 4, FEET = 5;

    record Frame(float dx, float dy, float dz, float yaw, float pitch, float body,
                 byte pose, byte flags, int[] items) {}

    final String name;
    UUID performer;
    String performerName = "";
    String world = "";
    /** Optional overrides applied when performing; empty = use the performer's own skin / default name. */
    String skin = "";
    String displayName = "";
    boolean hideName = false;
    double scale = 1.0;
    final List<BlockEvent> events = new ArrayList<>();
    double sx, sy, sz;   // start position
    float syaw;          // start yaw

    /** Distinct item stacks seen; index 0 is always air. */
    final List<ItemStack> palette = new ArrayList<>();
    final List<Frame> frames = new ArrayList<>();

    Recording(String name) {
        this.name = name;
        palette.add(new ItemStack(Material.AIR));
    }

    Look look() { return new Look(skin, displayName, hideName, scale); }

    double seconds() { return frames.size() / 20.0; }

    int paletteIndex(ItemStack it) {
        if (it == null || it.getType().isAir()) return 0;
        for (int i = 1; i < palette.size(); i++) {
            if (palette.get(i).isSimilar(it)) return i;
        }
        ItemStack copy = it.clone();
        copy.setAmount(1);
        palette.add(copy);
        return palette.size() - 1;
    }

    // ---------- file format ----------

    void write(Path file) throws IOException {
        try (DataOutputStream o = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(file)))) {
            o.writeInt(MAGIC);
            o.writeInt(VERSION);
            o.writeLong(performer.getMostSignificantBits());
            o.writeLong(performer.getLeastSignificantBits());
            o.writeUTF(performerName);
            o.writeUTF(world);
            o.writeDouble(sx); o.writeDouble(sy); o.writeDouble(sz);
            o.writeFloat(syaw);

            o.writeInt(palette.size() - 1);
            for (int i = 1; i < palette.size(); i++) {
                byte[] b = palette.get(i).serializeAsBytes();
                o.writeInt(b.length);
                o.write(b);
            }

            o.writeInt(frames.size());
            for (Frame f : frames) {
                o.writeFloat(f.dx()); o.writeFloat(f.dy()); o.writeFloat(f.dz());
                o.writeFloat(f.yaw()); o.writeFloat(f.pitch()); o.writeFloat(f.body());
                o.writeByte(f.pose());
                o.writeByte(f.flags());
                for (int i = 0; i < 6; i++) o.writeShort(f.items()[i]);
            }
            o.writeUTF(skin);
            o.writeUTF(displayName);
            o.writeBoolean(hideName);
            o.writeDouble(scale);
            o.writeInt(events.size());
            for (BlockEvent e : events) {
                o.writeInt(e.tick()); o.writeByte(e.kind());
                o.writeInt(e.x()); o.writeInt(e.y()); o.writeInt(e.z());
                o.writeUTF(e.data());
            }
        }
    }

    static Recording read(String name, Path file) throws IOException {
        try (DataInputStream in = new DataInputStream(new GZIPInputStream(Files.newInputStream(file)))) {
            if (in.readInt() != MAGIC) throw new IOException("Not a recording file");
            int version = in.readInt();
            if (version < 1 || version > VERSION) throw new IOException("Unsupported recording version " + version);

            Recording r = new Recording(name);
            r.performer = new UUID(in.readLong(), in.readLong());
            r.performerName = in.readUTF();
            r.world = in.readUTF();
            r.sx = in.readDouble(); r.sy = in.readDouble(); r.sz = in.readDouble();
            r.syaw = in.readFloat();

            int pal = in.readInt();
            for (int i = 0; i < pal; i++) {
                byte[] b = new byte[in.readInt()];
                in.readFully(b);
                r.palette.add(ItemStack.deserializeBytes(b));
            }

            int n = in.readInt();
            for (int k = 0; k < n; k++) {
                float dx = in.readFloat(), dy = in.readFloat(), dz = in.readFloat();
                float yaw = in.readFloat(), pitch = in.readFloat(), body = in.readFloat();
                byte pose = in.readByte(), flags = in.readByte();
                int[] items = new int[6];
                for (int i = 0; i < 6; i++) {
                    int idx = in.readUnsignedShort();
                    items[i] = idx < r.palette.size() ? idx : 0;
                }
                r.frames.add(new Frame(dx, dy, dz, yaw, pitch, body, pose, flags, items));
            }
            if (version >= 2) {
                r.skin = in.readUTF();
                r.displayName = in.readUTF();
            }
            if (version >= 3) {
                r.hideName = in.readBoolean();
                r.scale = in.readDouble();
                int ne = in.readInt();
                for (int k = 0; k < ne; k++) {
                    r.events.add(new BlockEvent(in.readInt(), in.readByte(), in.readInt(), in.readInt(), in.readInt(), in.readUTF()));
                }
            }
            return r;
        }
    }
}
