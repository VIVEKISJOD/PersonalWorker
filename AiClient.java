package dev.personalworker;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Optional free AI (Google Gemini free tier) that turns a sentence into ONE safe command.
 * The AI never runs anything: its answer is checked and executed by the same code as typed commands.
 * Without an API key, or if the AI fails, the built-in text understanding is used instead.
 */
final class AiClient {
    private static final String INSTRUCTIONS = "You translate a Minecraft player's message to their worker into JSON. "
            + "Answer with ONLY a JSON object with these keys: "
            + "\"action\" (one of: follow, stay, home, come, collect, make, farm, breed, guard, bodyguard, passive, "
            + "build, clear, status, gear, chat), "
            + "\"resource\" (for collect: wood, stone, coal, iron, copper, gold, redstone, lapis, diamond, emerald, dirt, sand), "
            + "\"item\" (for make: a Minecraft item name like iron_ingot), \"amount\" (integer), "
            + "\"crop\" (for farm: all, wheat, carrot, potato, beetroot, sugarcane, cactus, bamboo, melon, pumpkin), "
            + "\"animal\" (for breed: cow, sheep, pig, chicken), "
            + "\"design\" (for build: cottage, tower, mansion, castle), \"tier\" (1 to 4), "
            + "\"reply\" (a short friendly answer, at most 15 words). "
            + "Use action \"chat\" if the player is only talking. Never invent other keys.";

    private final PersonalWorkerPlugin plugin;
    private final HttpClient http = HttpClient.newHttpClient();
    private final Map<UUID, Long> last = new HashMap<>();

    AiClient(PersonalWorkerPlugin plugin) {
        this.plugin = plugin;
    }

    boolean enabled() {
        return plugin.getConfig().getBoolean("ai.enabled", false)
                && !plugin.getConfig().getString("ai.api-key", "").isBlank();
    }

    /** Asks the AI (in the background). Runs 'fallback' on the main thread if the AI can't be used. */
    void interpret(Player p, Worker w, String text, Runnable fallback) {
        long now = System.currentTimeMillis();
        Long prev = last.get(p.getUniqueId());
        if (prev != null && now - prev < 2000) {
            fallback.run();
            return;
        }
        last.put(p.getUniqueId(), now);
        String key = plugin.getConfig().getString("ai.api-key", "");
        String model = plugin.getConfig().getString("ai.model", "gemini-2.5-flash");
        int timeout = plugin.getConfig().getInt("ai.timeout-seconds", 15);
        JsonObject part = new JsonObject();
        part.addProperty("text", INSTRUCTIONS + "\nPlayer says: " + text);
        JsonArray parts = new JsonArray();
        parts.add(part);
        JsonObject content = new JsonObject();
        content.add("parts", parts);
        JsonArray contents = new JsonArray();
        contents.add(content);
        JsonObject gen = new JsonObject();
        gen.addProperty("temperature", 0);
        gen.addProperty("responseMimeType", "application/json");
        JsonObject body = new JsonObject();
        body.add("contents", contents);
        body.add("generationConfig", gen);
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://generativelanguage.googleapis.com/v1beta/models/"
                        + model + ":generateContent?key=" + key))
                .timeout(Duration.ofSeconds(timeout))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
        http.sendAsync(req, HttpResponse.BodyHandlers.ofString()).whenComplete((res, err) ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (err != null || res == null || res.statusCode() != 200) {
                        if (plugin.getConfig().getBoolean("debug", false)) {
                            plugin.getLogger().warning("AI request failed: "
                                    + (err != null ? err.toString() : "HTTP " + (res == null ? "?" : res.statusCode())));
                        }
                        fallback.run();
                        return;
                    }
                    try {
                        JsonObject root = JsonParser.parseString(res.body()).getAsJsonObject();
                        String txt = root.getAsJsonArray("candidates").get(0).getAsJsonObject()
                                .getAsJsonObject("content").getAsJsonArray("parts").get(0).getAsJsonObject()
                                .get("text").getAsString().trim();
                        if (txt.startsWith("```")) {
                            txt = txt.replaceAll("^```[a-zA-Z]*", "").replaceAll("```$", "").trim();
                        }
                        execute(p, w, JsonParser.parseString(txt).getAsJsonObject(), fallback);
                    } catch (RuntimeException ex) {
                        fallback.run();
                    }
                }));
    }

    private static String str(JsonObject j, String k) {
        JsonElement e = j.get(k);
        return e == null || e.isJsonNull() ? "" : e.getAsString();
    }

    private static int num(JsonObject j, String k, int def) {
        try {
            JsonElement e = j.get(k);
            return e == null || e.isJsonNull() ? def : e.getAsInt();
        } catch (RuntimeException ex) {
            return def;
        }
    }

    /** Every value from the AI is validated here, exactly like typed commands. */
    private void execute(Player p, Worker w, JsonObject j, Runnable fallback) {
        if (!p.isOnline() || plugin.manager().get(p.getUniqueId()) != w) {
            return;
        }
        String action = str(j, "action").toLowerCase(Locale.ROOT);
        String reply = str(j, "reply");
        int amount = num(j, "amount", plugin.getConfig().getInt("gui.default-amount", 64));
        boolean ok = true;
        switch (action) {
            case "follow" -> Actions.follow(p, w);
            case "stay" -> Actions.stay(p, w);
            case "home" -> Actions.home(p, w);
            case "come" -> Actions.come(p, w);
            case "status" -> Actions.status(p, w);
            case "clear" -> Actions.clearTasks(p, w);
            case "gear" -> Actions.gear(p, w);
            case "guard" -> Actions.guard(p, w);
            case "bodyguard" -> Actions.setCombat(p, w, CombatMode.BODYGUARD);
            case "passive" -> Actions.setCombat(p, w, CombatMode.PASSIVE);
            case "collect" -> {
                Resource r = Resource.parse(str(j, "resource"));
                ok = r != null && Actions.addCollect(p, w, r, amount, false);
            }
            case "make" -> {
                Material m = Recipes.parseItem(str(j, "item"));
                ok = m != null && Actions.addMake(p, w, m, amount, false);
            }
            case "farm" -> {
                String crop = FarmTask.parseCrop(str(j, "crop"));
                ok = crop != null && Actions.addFarm(p, w, crop);
            }
            case "breed" -> {
                EntityType t = BreedTask.parseAnimal(str(j, "animal"));
                ok = t != null && Actions.addBreed(p, w, t, Math.max(1, Math.min(8, num(j, "amount", 1))));
            }
            case "build" -> {
                int tier = num(j, "tier", 1);
                Build.prepare(p, w, str(j, "design"), Math.max(1, Math.min(4, tier)), "");
            }
            case "chat" -> {
            }
            default -> ok = false;
        }
        if (!reply.isBlank()) {
            w.chat(reply);
        } else if (!ok && action.length() > 0 && !action.equals("chat")) {
            fallback.run();
        }
    }
}
