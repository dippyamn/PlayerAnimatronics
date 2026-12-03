package dev.playeranimatronics;

import com.destroystokyo.paper.profile.PlayerProfile;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.Powerable;
import org.bukkit.block.data.type.Door;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.bukkit.scheduler.BukkitTask;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A mannequin acting out a Recording. */
final class Playback {

    private static final String HIDE_TEAM = "pa_hidden_names";

    final int id;
    final String tag;
    final Recording rec;
    private final PlayerAnimatronicsPlugin plugin;
    private final Mannequin m;
    private final World world;
    private final double ox, oy, oz, cos, sin;
    private final float dyaw;
    private final double speed;
    private final boolean loop;

    // smoothing
    private final boolean smoothPos;
    private final double rotAlpha;
    private boolean haveRot;
    private float curYaw, curPitch, curBody;

    // block replay
    private final boolean blocks, restoreAtEnd;
    private final int bx, by, bz;
    private int evIdx = 0;
    private final Map<Block, BlockData> originals = new LinkedHashMap<>();
    private boolean nameHidden;

    private BukkitTask task;
    private double pos = 0;
    private int lastIdx = -1;
    private final int[] shown = new int[6];
    private Pose shownPose;

    /**
     * @param origin  where the recording's start position maps to (also the world)
     * @param dyaw    rotation added to every recorded direction
     * @param tag     optional name so command blocks can refer to this performance; may be null
     * @param look    skin / name / nametag / size
     * @param blocks  replay recorded block placing/breaking/toggling (requires dyaw == 0)
     * @param restore put changed blocks back when the performance ends (blocks are always reset when a loop restarts)
     */
    Playback(PlayerAnimatronicsPlugin plugin, int id, String tag, Recording rec, Location origin, float dyaw,
             double speed, boolean loop, Look look, boolean blocks, boolean restore) {
        this.plugin = plugin;
        this.id = id;
        this.tag = tag;
        this.rec = rec;
        this.speed = speed;
        this.loop = loop;
        this.blocks = blocks;
        this.restoreAtEnd = restore;
        Arrays.fill(shown, -1);

        this.smoothPos = plugin.getConfig().getBoolean("position-smoothing", true);
        this.rotAlpha = Math.max(0.05, Math.min(1.0, plugin.getConfig().getDouble("rotation-smoothing", 0.65)));

        world = origin.getWorld();
        ox = origin.getX(); oy = origin.getY(); oz = origin.getZ();
        this.dyaw = dyaw;
        double d = Math.toRadians(dyaw);
        cos = Math.cos(d);
        sin = Math.sin(d);

        // block events keep their recorded coordinates, shifted by how far the performance was moved
        bx = (int) Math.round(ox - rec.sx);
        by = (int) Math.round(oy - rec.sy);
        bz = (int) Math.round(oz - rec.sz);

        PlayerProfile profile;
        PlayerProfile toFetch = null;
        String skin = look.skin();
        if (skin != null && !skin.isEmpty()) {
            Player online = Bukkit.getPlayerExact(skin);
            if (online != null) profile = online.getPlayerProfile();
            else { profile = Bukkit.createProfile(skin); toFetch = profile; }
        } else {
            profile = Bukkit.getPlayer(rec.performer) != null
                    ? Bukkit.getPlayer(rec.performer).getPlayerProfile()
                    : Bukkit.createProfile(rec.performer, rec.performerName);
        }
        ResolvableProfile resolvable = ResolvableProfile.resolvableProfile(profile);

        Recording.Frame f0 = rec.frames.get(0);
        Location first = new Location(world, ox + f0.dx() * cos - f0.dz() * sin, oy + f0.dy(),
                oz + f0.dx() * sin + f0.dz() * cos, f0.yaw() + dyaw, f0.pitch());
        double scale = Look.clampScale(look.scale());
        m = world.spawn(first, Mannequin.class, mm -> {
            mm.setProfile(resolvable);
            mm.setDescription(null);
            mm.setImmovable(true);
            mm.setGravity(false);
            mm.setInvulnerable(true);
            mm.setSilent(true);
            mm.setPersistent(false);
            mm.setAI(false);
            mm.setCollidable(false);
            AttributeInstance size = mm.getAttribute(Attribute.SCALE);
            if (size != null) size.setBaseValue(scale);
            if (look.hideName()) {
                mm.setCustomNameVisible(false);
            } else if (look.name() != null && !look.name().isEmpty()) {
                mm.customName(LegacyComponentSerializer.legacyAmpersand().deserialize(look.name()));
                mm.setCustomNameVisible(true);
            }
        });
        if (look.hideName()) hideNameTag();
        if (toFetch != null) fetchSkin(toFetch);
    }

    /** Hides the profile-name tag using a scoreboard team (works regardless of the entity's own name settings). */
    private void hideNameTag() {
        Scoreboard board = Bukkit.getScoreboardManager().getMainScoreboard();
        Team t = board.getTeam(HIDE_TEAM);
        if (t == null) {
            t = board.registerNewTeam(HIDE_TEAM);
            t.setOption(Team.Option.NAME_TAG_VISIBILITY, Team.OptionStatus.NEVER);
        }
        t.addEntry(m.getUniqueId().toString());
        nameHidden = true;
    }

    /** Looks up another player's skin (Mojang) off-thread, then swaps it onto the mannequin. */
    private void fetchSkin(PlayerProfile p) {
        p.update().thenAccept(done -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (m.isValid()) m.setProfile(ResolvableProfile.resolvableProfile(done));
        })).exceptionally(ex -> null);
    }

    void start() {
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    void stop() {
        if (task != null) task.cancel();
        if (blocks && restoreAtEnd) restoreBlocks();
        if (nameHidden) {
            Team t = Bukkit.getScoreboardManager().getMainScoreboard().getTeam(HIDE_TEAM);
            if (t != null) t.removeEntry(m.getUniqueId().toString());
        }
        if (m.isValid()) m.remove();
        plugin.playbacks.remove(id);
    }

    String describe() {
        return "#" + id + (tag != null ? " [" + tag + "]" : "") + " '" + rec.name + "' " + (loop ? "(loop) " : "") + "x" + speed;
    }

    // ---------- per tick ----------

    private void tick() {
        if (!m.isValid()) { stop(); return; }

        int n = rec.frames.size();
        pos += speed;
        boolean ended = false;
        if (pos >= n - 1) { pos = n - 1; ended = true; }

        int i0 = (int) pos;
        double f = pos - i0;
        Recording.Frame a = rec.frames.get(i0);
        Recording.Frame b = rec.frames.get(Math.min(i0 + 1, n - 1));

        // fire every swing between the last shown frame and this one
        for (int k = lastIdx + 1; k <= i0; k++) {
            byte fl = rec.frames.get(k).flags();
            if ((fl & Recording.SWING_MAIN) != 0) m.swingMainHand();
            if ((fl & Recording.SWING_OFF) != 0) m.swingOffHand();
        }
        lastIdx = i0;

        if (blocks) {
            List<Recording.BlockEvent> evs = rec.events;
            while (evIdx < evs.size() && (ended || evs.get(evIdx).tick() <= i0)) applyEvent(evs.get(evIdx++));
        }

        applyEquipment(a);
        applyPose(a);

        // position: cubic (Catmull-Rom) through the surrounding frames, so non-1x speeds don't look steppy
        double dx, dy, dz;
        if (smoothPos && f > 0) {
            Recording.Frame p0 = rec.frames.get(Math.max(i0 - 1, 0));
            Recording.Frame p3 = rec.frames.get(Math.min(i0 + 2, n - 1));
            dx = cubic(p0.dx(), a.dx(), b.dx(), p3.dx(), f);
            dy = cubic(p0.dy(), a.dy(), b.dy(), p3.dy(), f);
            dz = cubic(p0.dz(), a.dz(), b.dz(), p3.dz(), f);
        } else {
            dx = a.dx() + (b.dx() - a.dx()) * f;
            dy = a.dy() + (b.dy() - a.dy()) * f;
            dz = a.dz() + (b.dz() - a.dz()) * f;
        }

        // rotation: lerp between frames, then ease toward it so turns don't snap
        float ty = lerpAngle(a.yaw(), b.yaw(), f), tp = (float) (a.pitch() + (b.pitch() - a.pitch()) * f),
              tb = lerpAngle(a.body(), b.body(), f);
        if (!haveRot) { curYaw = ty; curPitch = tp; curBody = tb; haveRot = true; }
        else {
            curYaw += wrap(ty - curYaw) * rotAlpha;
            curPitch += (tp - curPitch) * rotAlpha;
            curBody += wrap(tb - curBody) * rotAlpha;
        }

        Location loc = new Location(world, ox + dx * cos - dz * sin, oy + dy, oz + dx * sin + dz * cos,
                curYaw + dyaw, curPitch);
        m.teleport(loc);
        m.setBodyYaw(curBody + dyaw);

        if (ended) {
            if (loop) {
                pos = 0;
                lastIdx = -1;
                evIdx = 0;
                haveRot = false;
                if (blocks) restoreBlocks(); // every loop starts from the same world state
                Arrays.fill(shown, -1);
            } else {
                stop();
            }
        }
    }

    private static double cubic(double p0, double p1, double p2, double p3, double t) {
        return 0.5 * ((2 * p1) + (-p0 + p2) * t + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t * t
                + (-p0 + 3 * p1 - 3 * p2 + p3) * t * t * t);
    }

    private static float wrap(float delta) { return ((delta + 540f) % 360f) - 180f; }

    private static float lerpAngle(float a, float b, double f) {
        return (float) (a + wrap(b - a) * f);
    }

    // ---------- block events ----------

    private void remember(Block b) { originals.putIfAbsent(b, b.getBlockData()); }

    void restoreBlocks() {
        for (Map.Entry<Block, BlockData> e : originals.entrySet()) e.getKey().setBlockData(e.getValue(), false);
        originals.clear();
    }

    private void applyEvent(Recording.BlockEvent e) {
        Block b = world.getBlockAt(e.x() + bx, e.y() + by, e.z() + bz);
        Location center = b.getLocation().add(0.5, 0.5, 0.5);
        switch (e.kind()) {
            case Recording.PLACE -> {
                BlockData d;
                try { d = Bukkit.createBlockData(e.data()); } catch (IllegalArgumentException ex) { return; }
                remember(b);
                b.setBlockData(d, false);
                world.playSound(center, d.getSoundGroup().getPlaceSound(), 1f, 0.8f);
            }
            case Recording.BREAK -> {
                BlockData old = b.getBlockData();
                if (old.getMaterial().isAir()) return;
                remember(b);
                world.spawnParticle(Particle.BLOCK, center, 25, 0.3, 0.3, 0.3, old);
                world.playSound(center, old.getSoundGroup().getBreakSound(), 1f, 0.8f);
                b.setType(Material.AIR, false); // no physics -> no item drops
            }
            case Recording.TOGGLE -> toggle(b);
            default -> { }
        }
    }

    /** Opens/closes doors, trapdoors, gates; flips levers; presses buttons. */
    private void toggle(Block b) {
        BlockData d = b.getBlockData();
        if (d instanceof Openable o) {
            boolean open = !o.isOpen();
            remember(b);
            o.setOpen(open);
            b.setBlockData(d, true);
            if (d instanceof Door door) { // both halves of a door must agree
                Block other = b.getRelative(door.getHalf() == Bisected.Half.BOTTOM
                        ? org.bukkit.block.BlockFace.UP : org.bukkit.block.BlockFace.DOWN);
                if (other.getType() == b.getType() && other.getBlockData() instanceof Openable oo) {
                    remember(other);
                    BlockData od = other.getBlockData();
                    ((Openable) od).setOpen(open);
                    other.setBlockData(od, true);
                }
            }
        } else if (d instanceof Powerable p) {
            remember(b);
            if (Tag.BUTTONS.isTagged(b.getType())) {
                p.setPowered(true);
                b.setBlockData(d, true);
                long delay = Tag.WOODEN_BUTTONS.isTagged(b.getType()) ? 30L : 20L;
                Material type = b.getType();
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    BlockData now = b.getBlockData();
                    if (b.getType() == type && now instanceof Powerable pp) {
                        pp.setPowered(false);
                        b.setBlockData(now, true);
                    }
                }, delay);
            } else {
                p.setPowered(!p.isPowered());
                b.setBlockData(d, true);
            }
        }
    }

    // ---------- pose / gear ----------

    private void applyPose(Recording.Frame a) {
        Pose p = switch (a.pose()) {
            case 1 -> Pose.SNEAKING;
            case 2 -> Pose.SWIMMING;
            case 3 -> Pose.FALL_FLYING;
            default -> Pose.STANDING;
        };
        if (p != shownPose) {
            shownPose = p;
            m.setPose(p, p != Pose.STANDING);
        }
    }

    private void applyEquipment(Recording.Frame a) {
        EntityEquipment eq = m.getEquipment();
        for (int i = 0; i < 6; i++) {
            int idx = a.items()[i];
            if (shown[i] == idx) continue;
            shown[i] = idx;
            ItemStack it = rec.palette.get(idx).clone();
            switch (i) {
                case Recording.MAIN -> eq.setItemInMainHand(it);
                case Recording.OFF -> eq.setItemInOffHand(it);
                case Recording.HEAD -> eq.setHelmet(it);
                case Recording.CHEST -> eq.setChestplate(it);
                case Recording.LEGS -> eq.setLeggings(it);
                default -> eq.setBoots(it);
            }
        }
    }
}
