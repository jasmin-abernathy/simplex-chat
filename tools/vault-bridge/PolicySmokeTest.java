package chat.simplex.app.vaultbridge;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CountDownLatch;

/** Runs without Android SDK, Gradle, Maven or any actual data deletion. */
public final class PolicySmokeTest {
    private static int checks = 0;
    private static void check(boolean condition, String label) {
        checks++;
        if (!condition) throw new AssertionError(label);
    }
    public static void main(String[] args) throws InterruptedException {
        check(!VaultBridgeGates.EXPORT_READY && !VaultBridgeGates.ERASE_READY, "gates");
        for (int mask = 0; mask < 64; mask++) {
            boolean allowed = FreshExportAdmission.allowed((mask & 1) != 0, (mask & 2) != 0,
                    (mask & 4) != 0, (mask & 8) != 0, (mask & 16) != 0, (mask & 32) != 0);
            check(allowed == (mask == 63), "precondition " + mask);
        }
        AtomicLong clock = new AtomicLong(100);
        LocalEmergencyArm arm = new LocalEmergencyArm(clock::get);
        check(!arm.consume(), "unarmed");
        arm.arm(); check(arm.active(), "armed");
        check(arm.consume() && !arm.consume(), "one shot");
        arm.arm(); clock.addAndGet(599999); check(arm.active(), "before expiry");
        clock.incrementAndGet(); check(!arm.consume(), "at expiry");
        arm.arm(); clock.decrementAndGet(); check(!arm.consume(), "clock rollback");
        arm.arm(); arm.revoke(); check(!arm.consume(), "revocation");
        arm.arm(); check(!new LocalEmergencyArm(clock::get).consume(), "new process");
        clock.set(-1); arm.arm(); check(!arm.active(), "invalid clock");
        clock.set(1000); arm.arm();
        AtomicInteger accepted = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        Runnable consumer = () -> {
            try { start.await(); if (arm.consume()) accepted.incrementAndGet(); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        };
        Thread[] threads = new Thread[16];
        for (int i = 0; i < threads.length; i++) { threads[i] = new Thread(consumer); threads[i].start(); }
        start.countDown();
        for (Thread thread : threads) thread.join();
        check(accepted.get() == 1, "concurrent consumption");
        System.out.println("Vault bridge policy: " + checks + " checks passed");
    }
}
