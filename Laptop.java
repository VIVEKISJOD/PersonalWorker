package dev.personalworker;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;

/** The Worker Control Laptop item. */
final class Laptop {
    private final PersonalWorkerPlugin plugin;
    private final NamespacedKey key;

    Laptop(PersonalWorkerPlugin plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "laptop");
    }

    ItemStack create() {
        ItemStack item = new ItemStack(Material.COMPARATOR);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(plain("&b&lWorker Control Laptop"));
        meta.lore(List.of(
                plain("&7Hold it and &fright-click&7 to open"),
                plain("&7your worker's control panel."),
                plain("&8Permanent: it cannot be dropped.")));
        meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    private Component plain(String legacy) {
        return plugin.messages().legacy(legacy).decoration(TextDecoration.ITALIC, false);
    }

    boolean is(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return false;
        }
        return item.getItemMeta().getPersistentDataContainer().has(key, PersistentDataType.BYTE);
    }

    boolean has(Player p) {
        for (ItemStack it : p.getInventory().getContents()) {
            if (is(it)) {
                return true;
            }
        }
        return false;
    }

    void give(Player p) {
        var left = p.getInventory().addItem(create());
        for (ItemStack l : left.values()) {
            p.getWorld().dropItemNaturally(p.getLocation(), l);
        }
    }
}
