package dev.personalworker;

import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Built-in understanding of simple sentences ("collect 64 coal", "follow me").
 * It works with no internet and no API key. Free AI chat is planned for a later phase.
 */
final class TextInterpreter {
    private static final Pattern COLLECT = Pattern.compile(
            "^(?:please |can you |could you )?(?:collect|get|gather|mine|bring me|bring|fetch|chop|cut|harvest|find)"
                    + " (?:me )?(?:(\\d+) )?(.+)$");
    private static final Pattern MAKE = Pattern.compile(
            "^(?:please |can you |could you )?(?:make|craft|smelt|cook|create|produce)"
                    + " (?:me )?(?:(\\d+) )?(.+)$");
    private static final String[] NOT_BUILT = {
            "build", "farm", "fish", "protect", "guard", "defend", "attack",
            "organize", "organise", "sort", "breed", "feed", "plant", "patrol"
    };

    private TextInterpreter() {
    }

    private static String normalize(String raw) {
        String t = raw.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
        for (String greet : new String[]{"hey worker ", "hi worker ", "worker "}) {
            if (t.startsWith(greet)) {
                t = t.substring(greet.length());
            }
        }
        return t;
    }

    private static boolean has(String text, String word) {
        return Pattern.compile("\\b" + Pattern.quote(word) + "\\b").matcher(text).find();
    }

    static void handle(PersonalWorkerPlugin plugin, Player p, Worker w, String raw) {
        Messages m = plugin.messages();
        String t = normalize(raw);
        if (t.isEmpty()) {
            w.chat(m.raw("say-unknown"));
            return;
        }

        if (has(t, "status") || has(t, "report") || t.contains("what are you doing")) {
            Actions.status(p, w);
            return;
        }
        if (t.contains("cancel all") || t.contains("cancel everything") || t.contains("clear tasks")) {
            w.cancelAll();
            w.chat(m.raw("say-cancelled"));
            return;
        }
        for (String word : NOT_BUILT) {
            if (has(t, word)) {
                w.chat(m.raw("say-not-built", "feature", word));
                return;
            }
        }

        Matcher mk = MAKE.matcher(t);
        if (mk.matches()) {
            Material item = Recipes.parseItem(mk.group(2));
            if (item == null) {
                w.chat(m.raw("say-unknown-item", "input", mk.group(2)));
                return;
            }
            int amount = mk.group(1) != null ? parseAmount(mk.group(1)) : 1;
            if (Actions.addMake(p, w, item, amount, false)) {
                w.chat(m.raw("say-ok"));
            }
            return;
        }

        String unknownResource = null;
        Matcher c = COLLECT.matcher(t);
        if (c.matches()) {
            Resource r = Resource.parse(c.group(2));
            if (r != null) {
                int amount = c.group(1) != null
                        ? parseAmount(c.group(1))
                        : plugin.getConfig().getInt("gui.default-amount", 64);
                if (Actions.addCollect(p, w, r, amount, false)) {
                    w.chat(m.raw("say-ok"));
                }
                return;
            }
            Material item = Recipes.parseItem(c.group(2));
            if (item != null) {
                int amount = c.group(1) != null ? parseAmount(c.group(1)) : 1;
                if (Actions.addMake(p, w, item, amount, false)) {
                    w.chat(m.raw("say-ok"));
                }
                return;
            }
            unknownResource = c.group(2);
        }

        if (has(t, "stay") || has(t, "wait") || t.contains("stand still") || t.contains("hold position")
                || t.contains("stop following") || t.equals("stop")) {
            Actions.stay(p, w);
        } else if (has(t, "follow")) {
            Actions.follow(p, w);
        } else if (has(t, "come")) {
            Actions.come(p, w);
        } else if (has(t, "home") || has(t, "dock") || has(t, "return") || t.contains("go back")) {
            Actions.home(p, w);
        } else if (unknownResource != null) {
            w.chat(m.raw("say-unknown-resource", "input", unknownResource, "list", String.join(", ", Resource.keys())));
        } else {
            w.chat(m.raw("say-unknown"));
        }
    }

    private static int parseAmount(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException ex) {
            return -1;
        }
    }
}
