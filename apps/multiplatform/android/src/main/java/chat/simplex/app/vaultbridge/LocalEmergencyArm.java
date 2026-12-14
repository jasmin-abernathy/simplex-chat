package chat.simplex.app.vaultbridge;

import java.util.function.LongSupplier;

/** Local, single-use emergency authorization. Process death/reboot clears it. */
public final class LocalEmergencyArm {
    private final LongSupplier elapsedMs;
    private Long armedAt;
    private static final long INTERVAL_MS = 10 * 60 * 1000L;

    public LocalEmergencyArm(LongSupplier elapsedMs) { this.elapsedMs = elapsedMs; }

    public synchronized void arm() {
        long now = elapsedMs.getAsLong();
        armedAt = now >= 0 ? now : null;
    }

    public synchronized void revoke() { armedAt = null; }

    public synchronized boolean active() {
        if (armedAt == null) return false;
        long now = elapsedMs.getAsLong();
        return now >= armedAt && now - armedAt < INTERVAL_MS;
    }

    public synchronized boolean consume() {
        boolean valid = active();
        armedAt = null;
        return valid;
    }
}
