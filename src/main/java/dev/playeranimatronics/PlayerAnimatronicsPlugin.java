package dev.playeranimatronics;

import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.Openable;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

public final class PlayerAnimatronicsPlugin extends JavaPlugin implements Listener {

    private RecordingStore store;
    final Map<UUID, Recorder> recorders = new HashMap<>();
    final Map<Integer, Playback> playbacks = new LinkedHashMap<>();
    private int nextId = 1;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        migrateOldRecordings();
        store = new RecordingStore(getDataFolder().toPath().resolve("recordings"));
        getServer().getPluginManager().registerEvents(this, this);

        PlayerAnimatronicsCommand cmd = new PlayerAnimatronicsCommand(this);
        PluginCommand pc = getCommand("playeranimatronics");
        if (pc != null) {
            pc.setExecutor(cmd);
            pc.setTabCompleter(cmd);
        }
    }

    @Override
    public void onDisable() {
        for (Playback p : new ArrayList<>(playbacks.values())) p.stop();
        for (UUID id : new ArrayList<>(recorders.keySet())) finishRecording(id, true);
    }

    /** One-time copy of recordings from the plugin's old name ("Performer"), if present. */
    private void migrateOldRecordings() {
        Path oldDir = getDataFolder().toPath().resolveSibling("Performer").resolve("recordings");
        Path newDir = getDataFolder().toPath().resolve("recordings");
        if (!Files.isDirectory(oldDir)) return;
        try (Stream<Path> st = Files.list(oldDir)) {
            Files.createDirectories(newDir);
            int copied = 0;
            for (Path f : st.filter(x -> x.getFileName().toString().endsWith(".rec")).toList()) {
                Path target = newDir.resolve(f.getFileName());
                if (!Files.exists(target)) { Files.copy(f, target); copied++; }
            }
            if (copied > 0) getLogger().info("Copied " + copied + " recording(s) from plugins/Performer.");
        } catch (IOException e) {
            getLogger().warning("Could not migrate old recordings: " + e);
        }
    }

    RecordingStore store() { return store; }

    /** Finds a running playback by its tag, or null. */
    Playback playbackByTag(String tag) {
        for (Playback p : playbacks.values()) if (tag.equalsIgnoreCase(p.tag)) return p;
        return null;
    }

    int nextPlaybackId() { return nextId++; }

    // ---------- recording ----------

    void startRecording(Player p, String name) {
        Recording rec = new Recording(name);
        rec.performer = p.getUniqueId();
        rec.performerName = p.getName();
        Recorder r = new Recorder(this, p, rec);
        recorders.put(p.getUniqueId(), r);
        r.start();
    }

    /** Stops a recording; saves it when {@code save} is true and it has frames. @return the recording or null */
    Recording finishRecording(UUID id, boolean save) {
        Recorder r = recorders.remove(id);
        if (r == null) return null;
        r.stop();
        Recording rec = r.recording();
        if (!save || rec.frames.isEmpty()) return null;
        try {
            store.save(rec);
        } catch (IOException e) {
            getLogger().warning("Could not save recording '" + rec.name + "': " + e);
            return null;
        }
        return rec;
    }

    // ---------- events ----------

    @EventHandler
    public void onAnimation(PlayerAnimationEvent e) {
        Recorder r = recorders.get(e.getPlayer().getUniqueId());
        if (r == null) return;
        r.markSwing(e.getAnimationType().name().equals("OFF_ARM_SWING") ? (byte) 2 : (byte) 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        Recorder r = recorders.get(e.getPlayer().getUniqueId());
        if (r == null || !r.isStarted()) return;
        if (e instanceof BlockMultiPlaceEvent multi) { // beds etc.
            for (BlockState st : multi.getReplacedBlockStates()) r.blockPlaced(st.getBlock());
        } else {
            r.blockPlaced(e.getBlockPlaced());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Recorder r = recorders.get(e.getPlayer().getUniqueId());
        if (r != null) r.blockBroken(e.getBlock());
    }

    /** Doors, trapdoors, fence gates, levers and buttons used by hand. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND) return;
        if (e.useInteractedBlock() == Event.Result.DENY || e.getClickedBlock() == null) return;
        Recorder r = recorders.get(e.getPlayer().getUniqueId());
        if (r == null || !r.isStarted()) return;
        Player p = e.getPlayer();
        if (p.isSneaking() && !p.getInventory().getItemInMainHand().getType().isAir()) return; // sneak-placing, not using
        Block b = e.getClickedBlock();
        Material t = b.getType();
        if (t == Material.IRON_DOOR || t == Material.IRON_TRAPDOOR) return;
        if (b.getBlockData() instanceof Openable || t == Material.LEVER || Tag.BUTTONS.isTagged(t)) r.blockToggled(b);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Recording saved = finishRecording(e.getPlayer().getUniqueId(), true);
        if (saved != null) getLogger().info("Saved recording '" + saved.name + "' (player left).");
    }

}
