package jp.ivrm.playerbridge.exchange;

import java.nio.file.Path;

/**
 * Runtime configuration for the Puffish -&gt; PMMO exchange
 * module (ivrm-web #2563 S2), following the ActivityConfig
 * convention: an environment variable or a system property,
 * disabled by default. The journal lives under
 * {@code config/ivrm/exchange/} in the game directory.
 */
public final class ExchangeConfig {
    private final boolean enabled;
    private final Path journalPath;

    public ExchangeConfig(boolean enabled, Path journalPath) {
        this.enabled = enabled;
        this.journalPath = journalPath;
    }

    public static ExchangeConfig load(Path gameDir) {
        boolean enabled = boolSetting("IVRM_EXCHANGE_ENABLED", "ivrm.exchange.enabled", false);
        Path stateDir = gameDir.resolve("config").resolve("ivrm").resolve("exchange");
        return new ExchangeConfig(enabled, stateDir.resolve("journal.json"));
    }

    private static String setting(String environmentName, String propertyName, String fallback) {
        String property = System.getProperty(propertyName);
        if (property != null && !property.isBlank()) {
            return property;
        }
        String environment = System.getenv(environmentName);
        return environment == null || environment.isBlank() ? fallback : environment;
    }

    private static boolean boolSetting(String environmentName, String propertyName, boolean fallback) {
        String raw = setting(environmentName, propertyName, Boolean.toString(fallback));
        if ("true".equalsIgnoreCase(raw)) return true;
        if ("false".equalsIgnoreCase(raw)) return false;
        throw new IllegalArgumentException(environmentName + " must be true or false");
    }

    public boolean enabled() {
        return enabled;
    }

    public Path journalPath() {
        return journalPath;
    }

    public String summary() {
        return "enabled=" + enabled + ", journalPath=" + journalPath;
    }
}
