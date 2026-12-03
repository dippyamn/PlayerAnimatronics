package dev.playeranimatronics;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.scheduler.BukkitTask;

/** Samples one player every server tick. */
final class Recorder {

    private final PlayerAnimatronicsPlugin plugin;
    private final Player player;
    private final Recording rec;
    private BukkitTask task;
    private int countdown;
    private final int maxTicks;
    private byte pending;
    private boolean started;

    Recorder(PlayerAnimatronicsPlugin plugin, Player player, Recording rec) {
        this.plugin = plugin;
        this.player = player;
        this.rec = rec;
        this.maxTicks = Math.max(1, plugin.getConfig().getInt("max-seconds", 120)) * 20;
    }

    Recording recording() { return rec; }

    void start() {
        countdown = Math.max(0, plugin.getConfig().getInt("countdown-seconds", 3)) * 20;
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    void stop() {
        if (task != null) task.cancel();
    }

    boolean isStarted() { return started; }

    // ---------- block actions (tick = index of the next frame) ----------

    void blockPlaced(Block b) {
        if (!started) return;
        BlockData d = b.getBlockData();
        add(Recording.PLACE, b, d);
        // double-height blocks (doors, tall plants): the upper half may not exist yet, so synthesize it
        if (isDouble(d) && ((Bisected) d).getHalf() == Bisected.Half.BOTTOM) {
            BlockData up = d.clone();
            ((Bisected) up).setHalf(Bisected.Half.TOP);
            add(Recording.PLACE, b.getRelative(BlockFace.UP), up);
        }
    }

    void blockBroken(Block b) {
        if (!started) return;
        BlockData d = b.getBlockData();
        add(Recording.BREAK, b, d);
        if (isDouble(d)) {
            Block other = b.getRelative(((Bisected) d).getHalf() == Bisected.Half.BOTTOM ? BlockFace.UP : BlockFace.DOWN);
            if (other.getType() == b.getType()) add(Recording.BREAK, other, other.getBlockData());
        }
    }

    void blockToggled(Block b) {
        if (started) add(Recording.TOGGLE, b, b.getBlockData());
    }

    private static boolean isDouble(BlockData d) {
        return d instanceof Bisected && !(d instanceof Stairs) && !(d instanceof TrapDoor);
    }

    private void add(byte kind, Block b, BlockData d) {
        rec.events.add(new Recording.BlockEvent(rec.frames.size(), kind, b.getX(), b.getY(), b.getZ(), d.getAsString()));
    }

    void markSwing(byte bit) {
        if (started) pending |= bit;
    }

    private void tick() {
        if (!player.isOnline()) return; // quit handler finishes the recording

        if (countdown > 0) {
            if (countdown % 20 == 0) {
                player.sendActionBar(Component.text("Recording starts in " + (countdown / 20) + "..."));
            }
            countdown--;
            return;
        }

        Location l = player.getLocation();
        if (!started) {
            started = true;
            rec.world = l.getWorld().getName();
            rec.sx = l.getX(); rec.sy = l.getY(); rec.sz = l.getZ();
            rec.syaw = l.getYaw();
            player.sendMessage("§cRecording '" + rec.name + "'... use /pa stop when done.");
        }

        int[] items = new int[6];
        PlayerInventory inv = player.getInventory();
        items[Recording.MAIN] = rec.paletteIndex(inv.getItemInMainHand());
        items[Recording.OFF] = rec.paletteIndex(inv.getItemInOffHand());
        items[Recording.HEAD] = rec.paletteIndex(inv.getHelmet());
        items[Recording.CHEST] = rec.paletteIndex(inv.getChestplate());
        items[Recording.LEGS] = rec.paletteIndex(inv.getLeggings());
        items[Recording.FEET] = rec.paletteIndex(inv.getBoots());

        Pose pose = player.getPose();
        byte p = switch (pose) {
            case SNEAKING -> 1;
            case SWIMMING -> 2;
            case FALL_FLYING -> 3;
            default -> 0;
        };

        rec.frames.add(new Recording.Frame(
                (float) (l.getX() - rec.sx), (float) (l.getY() - rec.sy), (float) (l.getZ() - rec.sz),
                l.getYaw(), l.getPitch(), player.getBodyYaw(),
                p, pending, items));
        pending = 0;

        player.sendActionBar(Component.text("● REC  " + String.format("%.1f", rec.seconds()) + "s"));

        if (rec.frames.size() >= maxTicks) {
            Recording saved = plugin.finishRecording(player.getUniqueId(), true);
            player.sendMessage(saved != null
                    ? "§eReached max length, saved '" + rec.name + "' (" + String.format("%.1f", saved.seconds()) + "s)."
                    : "§cReached max length but saving failed.");
        }
    }
}
