package com.example.donutprice;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class DonutPrice implements ClientModInitializer {
    private static final long CACHE_MS = 60_000; // odświeżanie co minutę
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5)).build();
    private final Map<String, Entry> cache = new ConcurrentHashMap<>();
    private String apiKey = "";

    private record Entry(String text, long time) {}

    @Override
    public void onInitializeClient() {
        Path file = FabricLoader.getInstance().getConfigDir().resolve("donutprice.txt");
        try {
            if (Files.exists(file)) apiKey = Files.readString(file).trim();
            else Files.createFile(file);
        } catch (Exception e) {
            System.err.println("[DonutPrice] Nie można odczytać klucza: " + e.getMessage());
        }

        ItemTooltipCallback.EVENT.register((stack, context, type, lines) -> {
            if (stack.isEmpty()) return;
            String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            if (apiKey.isEmpty()) {
                lines.add(Component.literal("AH: brak klucza w config/donutprice.txt")
                        .withStyle(ChatFormatting.RED));
                return;
            }
            lines.add(Component.literal(price(id)).withStyle(ChatFormatting.GOLD));
        });
    }

    // Nie blokuje gry: zwraca to, co jest w pamięci, i w razie potrzeby pobiera w tle
    private String price(String id) {
        long now = System.currentTimeMillis();
        Entry e = cache.get(id);
        if (e == null || now - e.time() > CACHE_MS) {
            String old = e == null ? "AH: sprawdzam..." : e.text();
            cache.put(id, new Entry(old, now));
            fetch(id);
            return old;
        }
        return e.text();
    }

    private void fetch(String id) {
        JsonObject body = new JsonObject();
        body.addProperty("search", id.substring(id.indexOf(':') + 1));
        body.addProperty("sort", "lowest_price");

        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("https://api.donutsmp.net/v1/auction/list/1"))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .method("GET", HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();

        http.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenApply(r -> r.statusCode() == 200
                        ? parse(r.body(), id)
                        : "AH: błąd API " + r.statusCode())
                .exceptionally(ex -> "AH: brak połączenia")
                .thenAccept(t -> cache.put(id, new Entry(t, System.currentTimeMillis())));
    }

    // Najniższa cena za sztukę wśród ofert dokładnie tego przedmiotu
    private String parse(String json, String id) {
        double best = Double.MAX_VALUE;
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        for (JsonElement el : root.getAsJsonArray("result")) {
            if (!el.isJsonObject()) continue;
            JsonObject offer = el.getAsJsonObject();
            JsonObject item = offer.getAsJsonObject("item");
            if (!id.equals(item.get("id").getAsString())) continue;
            int count = Math.max(1, item.get("count").getAsInt());
            best = Math.min(best, offer.get("price").getAsDouble() / count);
        }
        return best == Double.MAX_VALUE ? "AH: brak ofert" : "AH: od $" + format(best) + " / szt.";
    }

    private static String format(double v) {
        if (v >= 1e9) return String.format(Locale.US, "%.2fB", v / 1e9);
        if (v >= 1e6) return String.format(Locale.US, "%.2fM", v / 1e6);
        if (v >= 1e3) return String.format(Locale.US, "%.2fK", v / 1e3);
        return String.format(Locale.US, "%.2f", v);
    }
}
