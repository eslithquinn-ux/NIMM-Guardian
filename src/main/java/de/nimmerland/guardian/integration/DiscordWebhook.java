package de.nimmerland.guardian.integration;

import com.google.gson.JsonObject;
import de.nimmerland.guardian.core.Cooldowns;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.function.Supplier;

/** Optional, async, rate-limited Discord webhook. Never blocks the server thread. */
public final class DiscordWebhook {
    private final Supplier<String> url;
    private final Cooldowns cooldowns = new Cooldowns();
    private HttpClient client;

    public DiscordWebhook(Supplier<String> url) { this.url = url; }

    public void post(String text) {
        String u = url.get();
        if (u == null || u.isBlank() || !u.startsWith("https://")) return;
        if (!cooldowns.tryAcquire(text, System.currentTimeMillis(), 600_000)) return;
        if (client == null) client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        JsonObject o = new JsonObject();
        o.addProperty("content", text.length() > 1900 ? text.substring(0, 1900) : text);
        HttpRequest req = HttpRequest.newBuilder(URI.create(u)).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(o.toString())).build();
        client.sendAsync(req, HttpResponse.BodyHandlers.discarding())
                .exceptionally(e -> { de.nimmerland.guardian.Guardian.LOG.debug("[Guardian] Discord post failed: {}", e.toString()); return null; });
    }
}
