package jp.ivrm.playerbridge.exchange;

import org.slf4j.Logger;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The exchange orchestration (ivrm-web #2563 S2).
 *
 * <p>Sequence for a new exchange id:</p>
 * <ol>
 *   <li>journal a {@code processing} record (persisted
 *       before any game state is touched);</li>
 *   <li>resolve the player: offline or identity mismatch
 *       fails without deducting;</li>
 *   <li>check the Puffish balance: a shortfall fails
 *       without deducting;</li>
 *   <li>deduct, then grant the PMMO XP and verify the
 *       grant landed (XP delta read-back);</li>
 *   <li>if the grant fails after the deduction, restore
 *       the points and record {@code refunded}; if the
 *       restore also fails, the record stays
 *       {@code processing} — an unknown outcome that must
 *       be reconciled by a human, never auto-retried;</li>
 *   <li>journal the terminal outcome (persisted) and only
 *       then answer.</li>
 * </ol>
 *
 * <p>Re-executing a known id never converts twice: a
 * terminal record is returned as recorded, and a
 * {@code processing} record is reported as processing.
 * All entry points are synchronized and the command layer
 * runs them on the server thread.</p>
 */
public final class ExchangeService {
    private final ExchangeGateway gateway;
    private final ExchangeJournal journal;
    private final Logger logger;

    public ExchangeService(ExchangeGateway gateway, ExchangeJournal journal, Logger logger) {
        this.gateway = gateway;
        this.journal = journal;
        this.logger = logger;
    }

    public synchronized ExchangeOutcome execute(ExchangeParams params, String suppliedHash) {
        String hash = params.paramsHash();
        if (!hash.equals(suppliedHash)) {
            return new ExchangeOutcome(params.exchangeId(), hash,
                    ExchangeOutcome.FAILED, null, "params_hash_mismatch",
                    "supplied params hash does not match the arguments");
        }

        ExchangeOutcome existing = journal.get(params.exchangeId());
        if (existing != null) {
            if (!hash.equals(existing.paramsHash())) {
                return new ExchangeOutcome(params.exchangeId(), hash,
                        ExchangeOutcome.FAILED, null, "params_mismatch",
                        "exchange id already recorded with different parameters");
            }
            // Terminal records replay as recorded; a
            // processing record means an earlier run stopped
            // mid-conversion — unknown outcome, do not retry.
            return existing;
        }

        try {
            journal.put(new ExchangeOutcome(params.exchangeId(), hash,
                    ExchangeOutcome.PROCESSING, null, null, null));
        } catch (IOException exception) {
            logger.error("IVRM Exchange journal write failed before execution: reasonType={}",
                    exception.getClass().getSimpleName());
            return new ExchangeOutcome(params.exchangeId(), hash,
                    ExchangeOutcome.FAILED, null, "journal_unavailable",
                    "exchange journal could not be persisted");
        }

        ExchangeOutcome outcome = convert(params, hash);
        if (outcome.isTerminal()) {
            try {
                journal.put(outcome);
            } catch (IOException exception) {
                // The conversion happened but its record did
                // not persist: report processing (unknown)
                // rather than a terminal state the journal
                // cannot confirm after a restart.
                logger.error("IVRM Exchange journal write failed after execution: reasonType={}",
                        exception.getClass().getSimpleName());
                return new ExchangeOutcome(params.exchangeId(), hash,
                        ExchangeOutcome.PROCESSING, null, "journal_unavailable",
                        "exchange outcome could not be persisted");
            }
        }
        return outcome;
    }

    private ExchangeOutcome convert(ExchangeParams params, String hash) {
        ExchangeGateway.PlayerLookup lookup =
                gateway.lookupPlayer(params.playerUuid(), params.playerName());
        if (lookup == ExchangeGateway.PlayerLookup.OFFLINE) {
            return failed(params, hash, null, "player_offline", "player is not online");
        }
        if (lookup == ExchangeGateway.PlayerLookup.IDENTITY_MISMATCH) {
            return failed(params, hash, null, "player_identity_mismatch",
                    "online player does not match the requested uuid/name");
        }

        int balance = gateway.pointsLeft(params.playerUuid(), params.sourceCategory());
        if (balance < params.points()) {
            return failed(params, hash, balance, "insufficient_balance",
                    "puffish points left is below the requested amount");
        }

        gateway.deductPoints(params.playerUuid(), params.sourceCategory(), params.points());
        int balanceAfter = gateway.pointsLeft(params.playerUuid(), params.sourceCategory());

        long xpBefore = gateway.pmmoXp(params.playerUuid(), params.destinationSkill());
        try {
            gateway.grantPmmoXp(params.playerUuid(), params.destinationSkill(), params.xpAmount());
        } catch (RuntimeException exception) {
            return refund(params, hash, balanceAfter, "pmmo_grant_failed",
                    "pmmo grant threw: " + exception.getClass().getSimpleName());
        }
        long xpAfter = gateway.pmmoXp(params.playerUuid(), params.destinationSkill());
        if (xpAfter - xpBefore != params.xpAmount()) {
            return refund(params, hash, balanceAfter, "pmmo_grant_unverified",
                    "pmmo xp delta does not match the granted amount");
        }

        return new ExchangeOutcome(params.exchangeId(), hash,
                ExchangeOutcome.COMPLETED, balanceAfter, null, null);
    }

    private ExchangeOutcome refund(
            ExchangeParams params, String hash, int balanceAfter, String errorCode, String errorMessage) {
        try {
            gateway.restorePoints(params.playerUuid(), params.sourceCategory(), params.points());
        } catch (RuntimeException exception) {
            logger.error("IVRM Exchange refund failed; leaving exchange as processing: reasonType={}",
                    exception.getClass().getSimpleName());
            return new ExchangeOutcome(params.exchangeId(), hash,
                    ExchangeOutcome.PROCESSING, balanceAfter, "refund_failed",
                    "deduction could not be restored; manual reconciliation required");
        }
        int balance = gateway.pointsLeft(params.playerUuid(), params.sourceCategory());
        return new ExchangeOutcome(params.exchangeId(), hash,
                ExchangeOutcome.REFUNDED, balance, errorCode, errorMessage);
    }

    private ExchangeOutcome failed(
            ExchangeParams params, String hash, Integer balance, String errorCode, String errorMessage) {
        return new ExchangeOutcome(params.exchangeId(), hash,
                ExchangeOutcome.FAILED, balance, errorCode, errorMessage);
    }

    /**
     * The player's current Puffish balance per category
     * (ivrm-web #2686), for the portal's balance display.
     * Read-only by construction: it resolves the player
     * and reads pointsLeft, and never deducts, grants or
     * journals. Offline and identity mismatch answer
     * without any balance, in the exchange's fail-closed
     * posture.
     */
    public synchronized ExchangeBalance balance(UUID playerUuid, String playerName) {
        ExchangeGateway.PlayerLookup lookup = gateway.lookupPlayer(playerUuid, playerName);
        if (lookup == ExchangeGateway.PlayerLookup.OFFLINE) {
            return new ExchangeBalance(playerName, ExchangeBalance.OFFLINE, null, null);
        }
        if (lookup == ExchangeGateway.PlayerLookup.IDENTITY_MISMATCH) {
            return new ExchangeBalance(playerName, ExchangeBalance.FAILED, null,
                    "player_identity_mismatch");
        }
        Map<String, Integer> balances = new LinkedHashMap<>();
        for (String category : ExchangeParams.SOURCE_CATEGORIES) {
            balances.put(category, gateway.pointsLeft(playerUuid, category));
        }
        return new ExchangeBalance(playerName, ExchangeBalance.BALANCE, balances, null);
    }

    /** The recorded outcome for an id, or not_found / processing as recorded. */
    public synchronized ExchangeOutcome status(String exchangeId, String suppliedHash) {
        ExchangeOutcome existing = journal.get(exchangeId);
        if (existing == null) {
            return new ExchangeOutcome(exchangeId, suppliedHash,
                    ExchangeOutcome.NOT_FOUND, null, null, null);
        }
        if (!existing.paramsHash().equals(suppliedHash)) {
            return new ExchangeOutcome(exchangeId, existing.paramsHash(),
                    ExchangeOutcome.FAILED, null, "params_mismatch",
                    "exchange id recorded with different parameters");
        }
        return existing;
    }
}
