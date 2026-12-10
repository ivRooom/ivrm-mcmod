package jp.ivrm.playerbridge.exchange;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Validated parameters of one Puffish -&gt; PMMO exchange
 * (ivrm-web #2563 S2). Pure value type: no Minecraft or mod
 * classes, so the contract tests exercise it directly.
 *
 * <p>The agent (ivrm-web {@code tools/minecraft-whitelist-agent})
 * computes {@link #paramsHash()} over the same canonical
 * tuple and passes it with every command; this class
 * recomputes it from the command arguments and the command
 * layer refuses to run on a mismatch, so a journal entry can
 * never be settled against a different parameter set.</p>
 */
public record ExchangeParams(
        String exchangeId,
        UUID playerUuid,
        String playerName,
        String sourceCategory,
        int points,
        String destinationSkill,
        long xpAmount) {

    public static final List<String> SOURCE_CATEGORIES = List.of("combat", "mining");

    /** Mirrors PMMO_SKILLS in the API's minecraft-pmmo-core.ts. */
    public static final List<String> PMMO_SKILLS = List.of(
            "agility", "alchemy", "archery", "building", "charisma", "combat",
            "cooking", "crafting", "endurance", "engineering", "excavation",
            "farming", "fishing", "flying", "gunslinging", "hunter", "magic",
            "mining", "sailing", "slayer", "smithing", "swimming", "taming",
            "woodcutting");

    public static final int MAX_POINTS = 10_000;
    public static final long MAX_XP_PER_POINT = 1_000_000L;

    private static final Pattern EXCHANGE_ID = Pattern.compile("^mppe_[A-Za-z0-9_-]{8,}$");
    private static final Pattern PLAYER_NAME = Pattern.compile("^[A-Za-z0-9_]{3,16}$");
    private static final Pattern UUID_HEX = Pattern.compile("^[0-9a-f]{32}$");

    /**
     * Parses and validates raw command arguments. Any
     * contract violation throws IllegalArgumentException
     * with a stable machine-readable message; nothing is
     * defaulted or repaired (fail-closed).
     */
    public static ExchangeParams parse(
            String exchangeId,
            String playerUuid,
            String playerName,
            String sourceCategory,
            int points,
            String destinationSkill,
            long xpAmount) {
        if (exchangeId == null || !EXCHANGE_ID.matcher(exchangeId).matches()) {
            throw new IllegalArgumentException("invalid_exchange_id");
        }
        String uuidHex = playerUuid == null
                ? ""
                : playerUuid.replace("-", "").toLowerCase(Locale.ROOT);
        if (!UUID_HEX.matcher(uuidHex).matches()) {
            throw new IllegalArgumentException("invalid_player_uuid");
        }
        UUID uuid = UUID.fromString(dashed(uuidHex));
        if (playerName == null || !PLAYER_NAME.matcher(playerName).matches()) {
            throw new IllegalArgumentException("invalid_player_name");
        }
        if (sourceCategory == null || !SOURCE_CATEGORIES.contains(sourceCategory)) {
            throw new IllegalArgumentException("invalid_source_category");
        }
        if (points < 1 || points > MAX_POINTS) {
            throw new IllegalArgumentException("invalid_points");
        }
        if (destinationSkill == null || !PMMO_SKILLS.contains(destinationSkill)) {
            throw new IllegalArgumentException("invalid_destination_skill");
        }
        // The API snapshots xpAmount = points * xpPerPoint
        // with 1 <= xpPerPoint <= MAX_XP_PER_POINT; the mod
        // does not know the rate, but the product must be
        // consistent with one.
        if (xpAmount < points || xpAmount % points != 0
                || xpAmount / points > MAX_XP_PER_POINT) {
            throw new IllegalArgumentException("invalid_xp_amount");
        }
        return new ExchangeParams(
                exchangeId, uuid, playerName, sourceCategory, points, destinationSkill, xpAmount);
    }

    public String uuidHex() {
        return playerUuid.toString().replace("-", "");
    }

    /**
     * SHA-256 over the canonical JSON tuple
     * {@code [id, uuidHex, name, category, points, skill, xpAmount]}.
     * Every field is pattern-constrained by {@link #parse},
     * so no JSON escaping can occur. Must stay byte-identical
     * to the agent's hashExchangeParams.
     */
    public String paramsHash() {
        String canonical = "[\"" + exchangeId + "\",\"" + uuidHex() + "\",\""
                + playerName + "\",\"" + sourceCategory + "\"," + points + ",\""
                + destinationSkill + "\"," + xpAmount + "]";
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    private static String dashed(String hex) {
        return hex.substring(0, 8) + "-" + hex.substring(8, 12) + "-"
                + hex.substring(12, 16) + "-" + hex.substring(16, 20) + "-"
                + hex.substring(20);
    }
}
