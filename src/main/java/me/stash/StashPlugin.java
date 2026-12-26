package me.stash;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.block.Container;
import org.bukkit.block.TileState;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;

public class StashPlugin extends JavaPlugin implements Listener {
    private final Map<String, Long> lastAlert = new HashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getServer().getPluginManager().registerEvents(this, this);
    }

    /** The 5 x 4 x 5 area around the centre, always in the same order. */
    private List<Block> area(Block c) {
        List<Block> list = new ArrayList<>();
        for (int y = -1; y <= 2; y++)
            for (int x = -2; x <= 2; x++)
                for (int z = -2; z <= 2; z++) list.add(c.getRelative(x, y, z));
        return list;
    }

    private Block centre(String id) {
        var s = getConfig().getConfigurationSection("stashes." + id);
        World w = Bukkit.getWorld(s.getString("world", ""));
        return w == null ? null : w.getBlockAt(s.getInt("x"), s.getInt("y"), s.getInt("z"));
    }

    /** Id of a stash within the given distance of a block, or null. */
    private String find(Block b, int reach) {
        var root = getConfig().getConfigurationSection("stashes");
        if (root == null) return null;
        for (String id : root.getKeys(false)) {
            Block c = centre(id);
            if (c != null && c.getWorld().equals(b.getWorld())
                    && Math.abs(b.getX() - c.getX()) <= reach
                    && Math.abs(b.getZ() - c.getZ()) <= reach
                    && b.getY() >= c.getY() - reach + 1 && b.getY() <= c.getY() + reach) return id;
        }
        return null;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) return true;
        if (p.getGameMode() != GameMode.SPECTATOR) {
            say(p, "Use this in spectator mode.", NamedTextColor.RED);
            return true;
        }
        Block c = p.getLocation().getBlock();
        if (cmd.getName().equalsIgnoreCase("spawnstash")) spawn(p, c);
        else remove(p, c);
        return true;
    }

    private void spawn(Player p, Block c) {
        if (c.getY() - 1 < c.getWorld().getMinHeight() || c.getY() + 2 >= c.getWorld().getMaxHeight()) {
            say(p, "Too close to the world limit.", NamedTextColor.RED);
            return;
        }
        List<Block> blocks = area(c);
        if (find(c, 5) != null || blocks.stream().anyMatch(b -> b.getState() instanceof TileState)) {
            say(p, "Something is already here (a stash, chest, etc). Move a bit.", NamedTextColor.RED);
            return;
        }
        String path = "stashes." + System.currentTimeMillis() + ".";
        getConfig().set(path + "world", c.getWorld().getName());
        getConfig().set(path + "x", c.getX());
        getConfig().set(path + "y", c.getY());
        getConfig().set(path + "z", c.getZ());
        getConfig().set(path + "blocks", blocks.stream().map(b -> b.getBlockData().getAsString()).toList());
        saveConfig();

        for (Block b : blocks) {
            int x = b.getX() - c.getX(), y = b.getY() - c.getY(), z = b.getZ() - c.getZ();
            boolean shell = Math.abs(x) == 2 || Math.abs(z) == 2 || y == -1 || y == 2;
            Material m = !shell ? Material.AIR : y == -1 ? Material.SPRUCE_PLANKS : Material.COBBLED_DEEPSLATE;
            b.setType(m, false);
        }
        chest(c.getRelative(-1, 0, -1), new ItemStack(Material.DIAMOND, 7), new ItemStack(Material.IRON_INGOT, 23));
        chest(c.getRelative(1, 0, -1), new ItemStack(Material.GOLDEN_APPLE, 3), new ItemStack(Material.ENDER_PEARL, 8));
        c.getRelative(0, 0, -1).setType(Material.ENDER_CHEST, false);
        c.getRelative(-1, 0, 1).setType(Material.CRAFTING_TABLE, false);
        c.getRelative(1, 0, 1).setType(Material.FURNACE, false);
        c.getRelative(0, 0, 1).setType(Material.TORCH, false);
        say(p, "Stash spawned.", NamedTextColor.GREEN);
    }

    private void chest(Block b, ItemStack... loot) {
        b.setType(Material.CHEST, false);
        ((Chest) b.getState()).getBlockInventory().addItem(loot);
    }

    private void remove(Player p, Block at) {
        String id = find(at, 6);
        if (id == null) {
            say(p, "No stash nearby.", NamedTextColor.RED);
            return;
        }
        List<Block> blocks = area(centre(id));
        List<String> old = getConfig().getStringList("stashes." + id + ".blocks");
        for (int i = 0; i < blocks.size(); i++) {
            if (blocks.get(i).getState() instanceof Container box) box.getInventory().clear();
            blocks.get(i).setBlockData(Bukkit.createBlockData(old.get(i)), false);
        }
        getConfig().set("stashes." + id, null);
        saveConfig();
        say(p, "Stash removed.", NamedTextColor.GREEN);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        alert(e.getPlayer(), e.getBlock(), "broke a block of");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onOpen(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && b != null && b.getState() instanceof TileState)
            alert(e.getPlayer(), b, "opened something in");
    }

    private void alert(Player p, Block b, String what) {
        if (p.getGameMode() == GameMode.SPECTATOR || find(b, 2) == null) return;
        long now = System.currentTimeMillis();
        if (now - lastAlert.getOrDefault(p.getName(), 0L) < 10_000) return;
        lastAlert.put(p.getName(), now);
        String text = "[Stash] " + p.getName() + " " + what + " a stash at "
                + b.getX() + " " + b.getY() + " " + b.getZ() + " in " + b.getWorld().getName();
        getLogger().warning(text);
        for (Player admin : Bukkit.getOnlinePlayers())
            if (admin.hasPermission("stash.admin")) say(admin, text, NamedTextColor.RED);
    }

    private void say(Player p, String text, NamedTextColor color) {
        p.sendMessage(Component.text(text, color));
    }
}
