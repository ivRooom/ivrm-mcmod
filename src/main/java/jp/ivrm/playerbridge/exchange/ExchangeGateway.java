package jp.ivrm.playerbridge.exchange;

import java.util.UUID;

/**
 * The game-side operations the exchange service needs
 * (ivrm-web #2563 S2), abstracted so the orchestration can
 * be unit-tested without a running server. The production
 * implementation is {@link PuffishPmmoGateway} (Puffish
 * SkillsAPI + PMMO APIUtils); tests use a fake.
 *
 * <p>Every method is called on the server thread, so the
 * balance check, the deduction and the grant are atomic
 * with respect to other game logic.</p>
 */
public interface ExchangeGateway {

    enum PlayerLookup {
        ONLINE,
        OFFLINE,
        /** A player is online under the UUID but with a different name (or vice versa). */
        IDENTITY_MISMATCH
    }

    PlayerLookup lookupPlayer(UUID playerUuid, String playerName);

    /** Puffish points left (total - spent) in the category. */
    int pointsLeft(UUID playerUuid, String sourceCategory);

    /**
     * Deducts points under the module's dedicated point
     * source. Callers must have checked pointsLeft first;
     * implementations re-check and throw on a shortfall.
     */
    void deductPoints(UUID playerUuid, String sourceCategory, int points);

    /** Returns previously deducted points (the refund path). */
    void restorePoints(UUID playerUuid, String sourceCategory, int points);

    /** PMMO XP currently held in the skill (towards all levels, API semantics). */
    long pmmoXp(UUID playerUuid, String destinationSkill);

    void grantPmmoXp(UUID playerUuid, String destinationSkill, long xpAmount);
}
