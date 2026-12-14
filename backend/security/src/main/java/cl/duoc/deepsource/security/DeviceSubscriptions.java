package cl.duoc.deepsource.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public final class DeviceSubscriptions {
    private final BusinessStore store;

    DeviceSubscriptions(BusinessStore store) { this.store = store; }

    public void bind(String uid, String key, String token, String binding) {
        var installationId = installationId(key);
        if (token == null || !token.matches("[A-Za-z0-9_:\\-]{20,4096}")
                || binding == null || !binding.matches("[a-f0-9]{32}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid push subscription");
        }
        var device = store.pushInstallations().document(installationId);
        var tokenId = hash(token);
        var destination = store.pushTokens().document(tokenId);
        store.transaction(tx -> {
            var previous = tx.get(device).get();
            var existing = tx.get(destination).get();
            if (existing.exists() && !installationId.equals(existing.getString("installation"))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Push token belongs to another installation");
            }
            var oldId = previous.getString("tokenId");
            if (oldId != null && !oldId.equals(tokenId)) tx.delete(store.pushTokens().document(oldId));
            tx.set(device, Map.of("uid", uid, "tokenId", tokenId, "binding", binding));
            tx.set(destination, Map.of("installation", installationId, "uid", uid, "token", token,
                    "binding", binding, "updatedAt", Instant.now().getEpochSecond()));
            return null;
        });
    }

    public void remove(String uid, String key, String binding) {
        var device = store.pushInstallations().document(installationId(key));
        store.transaction(tx -> {
            var current = tx.get(device).get();
            if (uid.equals(current.getString("uid")) && java.util.Objects.equals(binding, current.getString("binding"))) {
                var tokenId = current.getString("tokenId");
                tx.delete(store.pushTokens().document(tokenId));
                tx.delete(device);
            }
            return null;
        });
    }

    private static String installationId(String key) {
        if (key == null || !key.matches("[a-f0-9]{64}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid installation proof");
        }
        return hash(key);
    }

    private static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }
}
