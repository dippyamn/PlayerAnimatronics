package dev.playeranimatronics;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.BlockCommandSender;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * /playeranimatronics (aliases /animatronic, /pa, /performer).
 *
 * Works from players, the console and command blocks. Every subcommand returns true on success and false on
 * failure, so command-block success counts / comparators / conditional blocks behave correctly. Anywhere a
 * player is needed, an entity selector (@p, @a[...], ...) or an exact player name can be given.
 */
final class PlayerAnimatronicsCommand implements TabExecutor {

    private static final String USAGE =
            "/pa record <name> [player] [overwrite] | stop [player] | cancel [player]\n"
          + "/pa play <name> [here [target] | at <x> <y> <z>] [yaw <deg>] [speed] [loop] [tag <tag>] [skin <player>] [name <text_with_underscores|hide>] [size <scale>] [blocks [restore]]\n"
          + "/pa skin <recording> <player|reset> | name <recording> <text|hide|reset> | size <recording> <scale|reset>\n"
          + "/pa stopplay [id|tag|all] | playing [tag] | list | delete <name>";

    private final PlayerAnimatronicsPlugin plugin;

    PlayerAnimatronicsCommand(PlayerAnimatronicsPlugin plugin) { this.plugin = plugin; }

    // ---------- helpers ----------

    private static boolean fail(CommandSender s, String msg) { s.sendMessage("§c" + msg); return false; }

    private static boolean ok(CommandSender s, String msg) { s.sendMessage(msg); return true; }

    /** Where the sender is: a player/entity location, a command block's center, or null (console). */
    private static Location senderLocation(CommandSender s) {
        if (s instanceof Entity e) return e.getLocation();
        if (s instanceof BlockCommandSender b) {
            Block bl = b.getBlock();
            return new Location(bl.getWorld(), bl.getX() + 0.5, bl.getY(), bl.getZ() + 0.5);
        }
        return null;
    }

    /** Selector ("@p", "@a[distance=..5]") or exact player name -> first matching entity, or null. */
    private static Entity resolveEntity(CommandSender s, String token) {
        if (token.startsWith("@")) {
            try {
                List<Entity> found = Bukkit.selectEntities(s, token);
                return found.isEmpty() ? null : found.get(0);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
        return Bukkit.getPlayerExact(token);
    }

    private static boolean looksLikeTarget(String token) {
        return token.startsWith("@") || Bukkit.getPlayerExact(token) != null;
    }

    /** Resolves a player: the given token, or the sender itself when the token is null. */
    private static Player resolvePlayer(CommandSender s, String token) {
        if (token == null) return s instanceof Player p ? p : null;
        return resolveEntity(s, token) instanceof Player p ? p : null;
    }

    /** Parses a coordinate, supporting "~" and "~offset" relative to {@code base}. */
    private static double coord(String s, double base) throws NumberFormatException {
        if (s.startsWith("~")) return base + (s.length() == 1 ? 0 : Double.parseDouble(s.substring(1)));
        return Double.parseDouble(s);
    }

    // ---------- command ----------

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] a) {
        if (a.length == 0) return usage(sender);
        RecordingStore store = plugin.store();

        switch (a[0].toLowerCase()) {
            case "record" -> {
                if (a.length < 2) return fail(sender, "/pa record <name> [player] [overwrite]");
                String name = a[1].toLowerCase();
                if (!RecordingStore.VALID_NAME.matcher(name).matches())
                    return fail(sender, "Names: 1-32 letters, numbers, _ or -.");

                boolean overwrite = false;
                String targetToken = null;
                for (int i = 2; i < a.length; i++) {
                    if (a[i].equalsIgnoreCase("overwrite")) overwrite = true;
                    else targetToken = a[i];
                }
                Player p = resolvePlayer(sender, targetToken);
                if (p == null) return fail(sender, targetToken == null
                        ? "Specify who to record: /pa record <name> <player|@selector>"
                        : "No matching player '" + targetToken + "'.");

                if (plugin.recorders.containsKey(p.getUniqueId()))
                    return fail(sender, p.getName() + " is already recording. /pa stop or /pa cancel.");
                if (store.exists(name) && !overwrite)
                    return fail(sender, "That name exists. Add 'overwrite' to replace it.");

                plugin.startRecording(p, name);
                return ok(sender, "§eRecording '" + name + "' for " + p.getName() + " - get ready...");
            }
            case "stop" -> {
                Player p = resolvePlayer(sender, a.length > 1 ? a[1] : null);
                if (p == null) return fail(sender, "Specify a player: /pa stop <player|@selector>");
                if (!plugin.recorders.containsKey(p.getUniqueId())) return fail(sender, p.getName() + " is not recording.");
                Recording r = plugin.finishRecording(p.getUniqueId(), true);
                if (r == null) return fail(sender, "Nothing was recorded (or saving failed).");
                return ok(sender, "§aSaved '" + r.name + "' (" + String.format("%.1f", r.seconds())
                        + "s" + (r.events.isEmpty() ? "" : ", " + r.events.size() + " block actions")
                        + "). Play it with /pa play " + r.name);
            }
            case "cancel" -> {
                Player p = resolvePlayer(sender, a.length > 1 ? a[1] : null);
                if (p == null) return fail(sender, "Specify a player: /pa cancel <player|@selector>");
                if (!plugin.recorders.containsKey(p.getUniqueId())) return fail(sender, p.getName() + " is not recording.");
                plugin.finishRecording(p.getUniqueId(), false);
                return ok(sender, "§7Recording discarded.");
            }
            case "play" -> {
                return play(sender, a, store);
            }
            case "skin" -> {
                if (a.length < 3) return fail(sender, "/pa skin <recording> <player|reset>");
                Recording r = loadForEdit(sender, a[1]);
                if (r == null) return false;
                if (a[2].equalsIgnoreCase("reset")) r.skin = "";
                else if (!SKIN_NAME.matcher(a[2]).matches()) return fail(sender, "Skin must be a Minecraft username (3-16 letters, numbers, _).");
                else r.skin = a[2];
                if (!saveEdit(sender, r)) return false;
                return ok(sender, r.skin.isEmpty() ? "§aSkin of '" + r.name + "' reset to the original performer."
                                                    : "§aSkin of '" + r.name + "' set to " + r.skin + ".");
            }
            case "name" -> {
                if (a.length < 3) return fail(sender, "/pa name <recording> <text|hide|reset>  (&a color codes ok; hide removes the nametag)");
                Recording r = loadForEdit(sender, a[1]);
                if (r == null) return false;
                String text = String.join(" ", java.util.Arrays.copyOfRange(a, 2, a.length));
                if (text.equalsIgnoreCase("reset")) text = "";
                if (text.length() > 64) return fail(sender, "Name too long (max 64 characters).");
                boolean hide = text.equalsIgnoreCase("hide");
                r.hideName = hide;
                r.displayName = hide ? "" : text;
                if (!saveEdit(sender, r)) return false;
                if (hide) return ok(sender, "§aNametag of '" + r.name + "' is now hidden.");
                return ok(sender, text.isEmpty() ? "§aName of '" + r.name + "' reset." : "§aName of '" + r.name + "' set to " + text.replace('&', '§') + "§a.");
            }
            case "size" -> {
                if (a.length < 3) return fail(sender, "/pa size <recording> <scale|reset>  (1 = normal, 0.0625 - 16)");
                Recording r = loadForEdit(sender, a[1]);
                if (r == null) return false;
                if (a[2].equalsIgnoreCase("reset")) r.scale = 1.0;
                else {
                    try { r.scale = parseScale(a[2]); }
                    catch (IllegalArgumentException e) { return fail(sender, "Size must be a number from " + Look.MIN_SCALE + " to " + Look.MAX_SCALE + "."); }
                }
                if (!saveEdit(sender, r)) return false;
                return ok(sender, "§aSize of '" + r.name + "' is now x" + r.scale + ".");
            }
            case "stopplay" -> {
                if (plugin.playbacks.isEmpty()) return fail(sender, "Nothing is performing.");
                if (a.length > 1 && !a[1].equalsIgnoreCase("all")) {
                    Playback pb = null;
                    try {
                        pb = plugin.playbacks.get(Integer.parseInt(a[1].replace("#", "")));
                    } catch (NumberFormatException e) {
                        pb = plugin.playbackByTag(a[1]);
                    }
                    if (pb == null) return fail(sender, "No performance with id/tag '" + a[1] + "'.");
                    pb.stop();
                    return ok(sender, "§aStopped " + pb.describe());
                }
                for (Playback pb : new ArrayList<>(plugin.playbacks.values())) pb.stop();
                return ok(sender, "§aStopped all performances.");
            }
            case "playing" -> {
                if (a.length > 1) { // command-block friendly: succeeds only if that tag/id is running
                    Playback pb = plugin.playbackByTag(a[1]);
                    if (pb == null) {
                        try { pb = plugin.playbacks.get(Integer.parseInt(a[1].replace("#", ""))); }
                        catch (NumberFormatException ignored) {}
                    }
                    return pb != null ? ok(sender, "§e" + pb.describe()) : fail(sender, "'" + a[1] + "' is not performing.");
                }
                if (plugin.playbacks.isEmpty()) return fail(sender, "Nothing is performing.");
                for (Playback pb : plugin.playbacks.values()) sender.sendMessage("§e" + pb.describe());
                return true;
            }
            case "list" -> {
                List<String> names = store.names();
                if (names.isEmpty()) return fail(sender, "No recordings yet. /pa record <name>");
                return ok(sender, "§eRecordings: §f" + String.join("§7, §f", names));
            }
            case "delete" -> {
                if (a.length < 2) return fail(sender, "/pa delete <name>");
                return store.delete(a[1].toLowerCase()) ? ok(sender, "§aDeleted.") : fail(sender, "No such recording.");
            }
            default -> { return usage(sender); }
        }
    }

    private static final java.util.regex.Pattern SKIN_NAME = java.util.regex.Pattern.compile("[A-Za-z0-9_]{3,16}");

    private static double parseScale(String s) {
        double v = Double.parseDouble(s.replace("x", ""));
        if (!(v >= Look.MIN_SCALE && v <= Look.MAX_SCALE)) throw new IllegalArgumentException("out of range");
        return v;
    }

    private Recording loadForEdit(CommandSender s, String rawName) {
        String name = rawName.toLowerCase();
        if (!plugin.store().exists(name)) { fail(s, "No recording called '" + name + "'."); return null; }
        try {
            return plugin.store().load(name);
        } catch (IOException e) {
            fail(s, "Couldn't read that recording: " + e.getMessage());
            return null;
        }
    }

    private boolean saveEdit(CommandSender s, Recording r) {
        try {
            plugin.store().save(r);
            return true;
        } catch (IOException e) {
            return fail(s, "Couldn't save: " + e.getMessage());
        }
    }

    private boolean play(CommandSender sender, String[] a, RecordingStore store) {
        if (a.length < 2) return fail(sender, "/pa play <name> [here [target] | at <x> <y> <z>] [yaw <deg>] [speed] [loop] [tag <tag>]");
        String name = a[1].toLowerCase();
        if (!store.exists(name)) return fail(sender, "No recording called '" + name + "'.");
        if (plugin.playbacks.size() >= plugin.getConfig().getInt("max-playbacks", 10))
            return fail(sender, "Too many performances running. /pa stopplay first.");

        boolean here = false, loop = false;
        double speed = 1.0;
        String tag = null;
        String skinArg = null, nameArg = null;
        boolean hideArg = false, blocksArg = false, restoreArg = false;
        Double sizeArg = null;
        String hereTarget = null;
        String[] atCoords = null;
        Float yawArg = null;

        for (int i = 2; i < a.length; i++) {
            String t = a[i];
            if (t.equalsIgnoreCase("here")) {
                here = true;
                if (i + 1 < a.length && looksLikeTarget(a[i + 1])) hereTarget = a[++i];
            } else if (t.equalsIgnoreCase("at")) {
                if (i + 3 >= a.length) return fail(sender, "'at' needs three coordinates: at <x> <y> <z>");
                atCoords = new String[]{a[i + 1], a[i + 2], a[i + 3]};
                i += 3;
            } else if (t.equalsIgnoreCase("yaw")) {
                if (i + 1 >= a.length) return fail(sender, "'yaw' needs a number of degrees.");
                try { yawArg = Float.parseFloat(a[++i]); }
                catch (NumberFormatException e) { return fail(sender, "Bad yaw '" + a[i] + "'."); }
            } else if (t.equalsIgnoreCase("tag")) {
                if (i + 1 >= a.length) return fail(sender, "'tag' needs a name.");
                tag = a[++i].toLowerCase();
                if (!RecordingStore.VALID_NAME.matcher(tag).matches() || tag.chars().allMatch(Character::isDigit))
                    return fail(sender, "Tags: 1-32 letters, numbers, _ or -, and not only digits.");
            } else if (t.equalsIgnoreCase("skin")) {
                if (i + 1 >= a.length || !SKIN_NAME.matcher(a[i + 1]).matches())
                    return fail(sender, "'skin' needs a Minecraft username.");
                skinArg = a[++i];
            } else if (t.equalsIgnoreCase("name")) {
                if (i + 1 >= a.length) return fail(sender, "'name' needs a text (use _ for spaces).");
                String nm = a[++i];
                if (nm.equalsIgnoreCase("hide")) hideArg = true;
                else nameArg = nm.replace('_', ' ');
            } else if (t.equalsIgnoreCase("size")) {
                if (i + 1 >= a.length) return fail(sender, "'size' needs a number.");
                try { sizeArg = parseScale(a[++i]); }
                catch (IllegalArgumentException e) { return fail(sender, "Size must be a number from " + Look.MIN_SCALE + " to " + Look.MAX_SCALE + "."); }
            } else if (t.equalsIgnoreCase("blocks")) {
                blocksArg = true;
            } else if (t.equalsIgnoreCase("restore")) {
                restoreArg = true;
            } else if (t.equalsIgnoreCase("loop")) {
                loop = true;
            } else {
                try { speed = Double.parseDouble(t.replace("x", "")); }
                catch (NumberFormatException e) { return fail(sender, "Unknown option '" + t + "'."); }
            }
        }
        if (here && atCoords != null) return fail(sender, "Use either 'here' or 'at', not both.");
        speed = Math.max(0.1, Math.min(speed, plugin.getConfig().getDouble("max-speed", 4.0)));

        // A tagged performance that is already running is left alone, so repeating command blocks don't pile up.
        if (tag != null && plugin.playbackByTag(tag) != null)
            return fail(sender, "A performance tagged '" + tag + "' is already running.");

        Recording rec;
        try {
            rec = store.load(name);
        } catch (IOException e) {
            return fail(sender, "Couldn't read that recording: " + e.getMessage());
        }
        if (rec.frames.isEmpty()) return fail(sender, "That recording is empty.");

        Location origin;
        float dyaw;
        Location me = senderLocation(sender);

        if (here) {
            Entity target = hereTarget != null ? resolveEntity(sender, hereTarget)
                    : (sender instanceof Entity e ? e : null);
            if (hereTarget != null && target == null) return fail(sender, "No matching target '" + hereTarget + "'.");
            if (target != null) {
                // 3 blocks in front of the target, performer's start direction facing them
                Location p = target.getLocation();
                double rad = Math.toRadians(p.getYaw());
                origin = new Location(p.getWorld(), p.getX() - Math.sin(rad) * 3, p.getY(), p.getZ() + Math.cos(rad) * 3);
                dyaw = p.getYaw() + 180f - rec.syaw;
            } else if (sender instanceof BlockCommandSender) {
                // From a command block: perform on top of the block, in the recorded orientation
                origin = me.clone().add(0, 1, 0);
                dyaw = 0;
            } else {
                return fail(sender, "'here' needs a player or command block; use 'here <player>' or 'at <x> <y> <z>'.");
            }
        } else if (atCoords != null) {
            if (me == null && java.util.Arrays.stream(atCoords).anyMatch(c -> c.startsWith("~")))
                return fail(sender, "'~' coordinates need a player or command block.");
            World world = me != null ? me.getWorld() : Bukkit.getWorld(rec.world);
            if (world == null) return fail(sender, "World '" + rec.world + "' isn't loaded.");
            try {
                origin = new Location(world,
                        coord(atCoords[0], me != null ? me.getX() : 0),
                        coord(atCoords[1], me != null ? me.getY() : 0),
                        coord(atCoords[2], me != null ? me.getZ() : 0));
            } catch (NumberFormatException e) {
                return fail(sender, "Bad coordinates: " + String.join(" ", atCoords));
            }
            dyaw = 0;
        } else {
            World world = Bukkit.getWorld(rec.world);
            if (world == null) return fail(sender, "World '" + rec.world + "' isn't loaded. Try 'here' or 'at'.");
            origin = new Location(world, rec.sx, rec.sy, rec.sz);
            dyaw = 0;
        }
        // 'yaw <deg>' = the direction the performer faces at the start (works with 'at' and the default placement)
        if (yawArg != null && !here) dyaw = yawArg - rec.syaw;

        if (blocksArg) {
            float turn = ((dyaw % 360f) + 360f) % 360f;
            if (turn > 0.5f && turn < 359.5f)
                return fail(sender, "'blocks' needs the performance to keep its recorded orientation "
                        + "(use the default placement or 'at', and don't use 'here <player>' or 'yaw').");
        }
        Look base = rec.look();
        Look look = new Look(
                skinArg != null ? skinArg : base.skin(),
                nameArg != null ? nameArg : base.name(),
                hideArg || (nameArg == null && base.hideName()),
                sizeArg != null ? sizeArg : base.scale());

        Playback pb = new Playback(plugin, plugin.nextPlaybackId(), tag, rec, origin, dyaw, speed, loop,
                look, blocksArg, restoreArg);
        plugin.playbacks.put(pb.id, pb);
        pb.start();
        return ok(sender, "§aPerforming " + pb.describe()
                + (loop ? " §7(/pa stopplay " + (tag != null ? tag : pb.id) + " to end)" : ""));
    }

    private boolean usage(CommandSender s) {
        for (String line : USAGE.split("\n")) s.sendMessage("§e" + line);
        return false;
    }

    // ---------- tab completion ----------

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String label, String[] a) {
        if (a.length == 1) return List.of("record", "stop", "cancel", "play", "skin", "name", "size", "stopplay", "playing", "list", "delete");
        String sub = a[0].toLowerCase();
        if (a.length == 2 && List.of("play", "delete", "skin", "name", "size").contains(sub)) return plugin.store().names();
        if (a.length == 2 && sub.equals("stopplay")) {
            List<String> ids = new ArrayList<>(List.of("all"));
            plugin.playbacks.values().forEach(p -> { ids.add(String.valueOf(p.id)); if (p.tag != null) ids.add(p.tag); });
            return ids;
        }
        if (a.length == 2 && sub.equals("playing")) {
            List<String> ids = new ArrayList<>();
            plugin.playbacks.values().forEach(p -> { if (p.tag != null) ids.add(p.tag); });
            return ids;
        }
        if (a.length >= 3 && sub.equals("record")) {
            List<String> out = new ArrayList<>(List.of("overwrite", "@p", "@s"));
            Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
            return out;
        }
        if (a.length == 2 && (sub.equals("stop") || sub.equals("cancel"))) {
            List<String> out = new ArrayList<>(List.of("@p", "@s"));
            Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
            return out;
        }
        if (a.length == 3 && sub.equals("skin")) {
            List<String> out = new ArrayList<>(List.of("reset"));
            Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
            return out;
        }
        if (a.length == 3 && sub.equals("name")) return List.of("hide", "reset");
        if (a.length == 3 && sub.equals("size")) return List.of("0.5", "2", "reset");
        if (a.length >= 3 && sub.equals("play")) {
            if (a[a.length - 2].equalsIgnoreCase("name")) return List.of("hide");
            if (a[a.length - 2].equalsIgnoreCase("size")) return List.of("0.5", "2");
            if (a[a.length - 2].equalsIgnoreCase("skin")) {
                List<String> out = new ArrayList<>();
                Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
                return out;
            }
            String prev = a[a.length - 2].toLowerCase();
            if (prev.equals("here")) {
                List<String> out = new ArrayList<>(List.of("@p", "@s"));
                Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
                return out;
            }
            if (prev.equals("at") || a.length >= 4 && a[a.length - 3].equalsIgnoreCase("at")
                    || a.length >= 5 && a[a.length - 4].equalsIgnoreCase("at")) return List.of("~");
            return List.of("here", "at", "yaw", "tag", "skin", "name", "size", "blocks", "restore", "loop", "0.5", "2");
        }
        return List.of();
    }
}
