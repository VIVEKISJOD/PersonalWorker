package dev.personalworker;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Reads messages.yml and sends coloured messages. */
final class Messages {
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    private final PersonalWorkerPlugin plugin;
    private YamlConfiguration cfg = new YamlConfiguration();

    Messages(PersonalWorkerPlugin plugin) {
        this.plugin = plugin;
    }

    void load() {
        File file = new File(plugin.getDataFolder(), "messages.yml");
        if (!file.exists()) {
            plugin.saveResource("messages.yml", false);
        }
        cfg = YamlConfiguration.loadConfiguration(file);
        InputStream in = plugin.getResource("messages.yml");
        if (in != null) {
            cfg.setDefaults(YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8)));
        }
    }

    /** Text with {placeholders} filled in. Pass pairs: "name", value, "name2", value2 ... */
    String raw(String key, Object... pairs) {
        String s = cfg.getString(key);
        if (s == null) {
            return "&c[missing message: " + key + "]";
        }
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            s = s.replace("{" + pairs[i] + "}", String.valueOf(pairs[i + 1]));
        }
        return s;
    }

    List<String> list(String key) {
        return cfg.getStringList(key);
    }

    Component component(String key, Object... pairs) {
        return LEGACY.deserialize(raw(key, pairs));
    }

    Component legacy(String text) {
        return LEGACY.deserialize(text);
    }

    /** Sends a message with the plugin prefix in front. */
    void send(CommandSender to, String key, Object... pairs) {
        to.sendMessage(LEGACY.deserialize(cfg.getString("prefix", "") + raw(key, pairs)));
    }

    /** Sends a message without the prefix. */
    void sendPlain(CommandSender to, String key, Object... pairs) {
        to.sendMessage(component(key, pairs));
    }

    void sendText(CommandSender to, String text) {
        to.sendMessage(LEGACY.deserialize(text));
    }
}
