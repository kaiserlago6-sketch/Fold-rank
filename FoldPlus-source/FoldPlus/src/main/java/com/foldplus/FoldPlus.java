package com.foldplus;

import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.GameMode;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Merchant;
import org.bukkit.inventory.MerchantInventory;
import org.bukkit.inventory.MerchantRecipe;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public class FoldPlus extends JavaPlugin implements Listener {

    private static final String PERM = "foldplus.rank";

    private double discountPercent;
    private double oreChance;
    private int stringAmount;
    private boolean fillInventory;
    private long cooldownMs;
    private final Map<UUID, Long> cooldowns = new HashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadValues();
        getServer().getPluginManager().registerEvents(this, this);
    }

    private void loadValues() {
        reloadConfig();
        discountPercent = Math.max(0, Math.min(100, getConfig().getDouble("villager-discount-percent", 50)));
        oreChance = Math.max(0, Math.min(100, getConfig().getDouble("double-ore-chance-percent", 25)));
        stringAmount = Math.max(1, getConfig().getInt("string.amount", 64));
        fillInventory = getConfig().getBoolean("string.fill-inventory", true);
        cooldownMs = Math.max(0, getConfig().getLong("string.cooldown-seconds", 0)) * 1000L;
    }

    private String msg(String key) {
        String s = getConfig().getString("messages." + key, "");
        return ChatColor.translateAlternateColorCodes('&', s);
    }

    // ------------------------------------------------------------------
    // Villager discount
    // ------------------------------------------------------------------
    @EventHandler(priority = EventPriority.HIGH)
    public void onTradeOpen(InventoryOpenEvent e) {
        if (!(e.getPlayer() instanceof Player player)) return;
        if (!player.hasPermission(PERM)) return;
        if (!(e.getInventory() instanceof MerchantInventory mi)) return;

        Merchant merchant = mi.getMerchant();
        if (!(merchant instanceof Villager)) return;

        for (int i = 0; i < merchant.getRecipeCount(); i++) {
            MerchantRecipe recipe = merchant.getRecipe(i);
            List<ItemStack> ingredients = recipe.getIngredients();
            if (ingredients.isEmpty()) continue;

            int base = ingredients.get(0).getAmount();
            int target = (int) Math.max(1, Math.round(base * (1.0 - discountPercent / 100.0)));

            // Cancel out demand pricing so the final price is exactly "target".
            int demandAdjust = Math.max(0,
                    (int) Math.floor(base * recipe.getDemand() * recipe.getPriceMultiplier()));

            recipe.setSpecialPrice(target - base - demandAdjust);
            merchant.setRecipe(i, recipe);
        }
    }

    // ------------------------------------------------------------------
    // Chance to double ores
    // ------------------------------------------------------------------
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOreBreak(BlockBreakEvent e) {
        Player player = e.getPlayer();
        if (!player.hasPermission(PERM)) return;
        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) return;

        Block block = e.getBlock();
        if (!isOre(block.getType())) return;

        ItemStack tool = player.getInventory().getItemInMainHand();
        // Silk touch drops the ore block itself, don't duplicate that.
        if (tool.containsEnchantment(Enchantment.SILK_TOUCH)) return;

        if (ThreadLocalRandom.current().nextDouble() * 100.0 >= oreChance) return;

        for (ItemStack drop : block.getDrops(tool, player)) {
            block.getWorld().dropItemNaturally(block.getLocation().add(0.5, 0.5, 0.5), drop);
        }
    }

    private boolean isOre(Material m) {
        return m.name().endsWith("_ORE") || m == Material.ANCIENT_DEBRIS;
    }

    // ------------------------------------------------------------------
    // Commands
    // ------------------------------------------------------------------
    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (cmd.getName().equalsIgnoreCase("foldplus")) {
            if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
                loadValues();
                sender.sendMessage(ChatColor.GREEN + "FoldPlus config reloaded.");
            } else {
                sender.sendMessage(ChatColor.YELLOW + "Usage: /foldplus reload");
            }
            return true;
        }

        if (cmd.getName().equalsIgnoreCase("string")) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage("Players only.");
                return true;
            }
            if (!player.hasPermission(PERM)) {
                player.sendMessage(msg("no-permission"));
                return true;
            }

            long now = System.currentTimeMillis();
            Long last = cooldowns.get(player.getUniqueId());
            if (cooldownMs > 0 && last != null && now - last < cooldownMs) {
                long left = (cooldownMs - (now - last) + 999) / 1000;
                player.sendMessage(msg("string-cooldown").replace("%seconds%", String.valueOf(left)));
                return true;
            }

            // Never replaces or removes existing items, only uses free space.
            int space = countSpace(player.getInventory(), Material.STRING);
            if (space <= 0) {
                player.sendMessage(msg("string-full"));
                return true;
            }

            int toGive = fillInventory ? space : stringAmount;
            if (!fillInventory && space < toGive) {
                player.sendMessage(msg("string-full"));
                return true;
            }

            int remaining = toGive;
            while (remaining > 0) {
                int chunk = Math.min(remaining, Material.STRING.getMaxStackSize());
                player.getInventory().addItem(new ItemStack(Material.STRING, chunk));
                remaining -= chunk;
            }

            cooldowns.put(player.getUniqueId(), now);
            player.sendMessage(msg("string-given").replace("%amount%", String.valueOf(toGive)));
            return true;
        }
        return false;
    }

    /** Counts how many of this item fit in the main inventory (hotbar + storage) without changing anything. */
    private int countSpace(PlayerInventory inv, Material type) {
        int space = 0;
        for (ItemStack item : inv.getStorageContents()) {
            if (item == null || item.getType() == Material.AIR) {
                space += type.getMaxStackSize();
            } else if (item.getType() == type && item.getAmount() < item.getMaxStackSize()
                    && !item.hasItemMeta()) {
                space += item.getMaxStackSize() - item.getAmount();
            }
        }
        return space;
    }
}
