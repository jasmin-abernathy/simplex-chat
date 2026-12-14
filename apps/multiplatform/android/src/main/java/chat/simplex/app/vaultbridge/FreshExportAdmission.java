package chat.simplex.app.vaultbridge;

/** No silent downgrade: every independent precondition must hold. */
public final class FreshExportAdmission {
    private FreshExportAdmission() {}

    public static boolean allowed(boolean optIn, boolean appBackground, boolean chatExplicitlyStopped,
                                  boolean engineStopped, boolean databaseUnchanged, boolean encryptedAndRecoverable) {
        return optIn && appBackground && chatExplicitlyStopped && engineStopped
                && databaseUnchanged && encryptedAndRecoverable;
    }
}
