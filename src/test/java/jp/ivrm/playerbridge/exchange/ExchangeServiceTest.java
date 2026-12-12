package jp.ivrm.playerbridge.exchange;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ExchangeServiceTest {
    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private static final class FakeGateway implements ExchangeGateway {
        PlayerLookup lookup = PlayerLookup.ONLINE;
        int balance = 20;
        java.util.Map<String, Integer> byCategory = java.util.Map.of();
        long xp = 1_000L;
        int deductCalls;
        int restoreCalls;
        int grantCalls;
        boolean failGrant;
        boolean failRestore;

        @Override
        public PlayerLookup lookupPlayer(UUID playerUuid, String playerName) {
            return lookup;
        }

        @Override
        public int pointsLeft(UUID playerUuid, String sourceCategory) {
            return byCategory.getOrDefault(sourceCategory, balance);
        }

        @Override
        public void deductPoints(UUID playerUuid, String sourceCategory, int points) {
            deductCalls++;
            balance -= points;
        }

        @Override
        public void restorePoints(UUID playerUuid, String sourceCategory, int points) {
            restoreCalls++;
            if (failRestore) {
                throw new IllegalStateException("restore failed");
            }
            balance += points;
        }

        @Override
        public long pmmoXp(UUID playerUuid, String destinationSkill) {
            return xp;
        }

        @Override
        public void grantPmmoXp(UUID playerUuid, String destinationSkill, long xpAmount) {
            grantCalls++;
            if (failGrant) {
                throw new IllegalStateException("grant failed");
            }
            xp += xpAmount;
        }
    }

    private ExchangeService service(FakeGateway gateway, Path dir) {
        ExchangeJournal journal = new ExchangeJournal(
                dir.resolve("journal.json"), LoggerFactory.getLogger("test"));
        return new ExchangeService(gateway, journal, LoggerFactory.getLogger("test"));
    }

    private ExchangeParams params(String id, int points, long xpAmount) {
        return ExchangeParams.parse(id, PLAYER.toString(), "Steve", "combat", points, "magic", xpAmount);
    }

    @Test
    void completesOnceAndReplaysTheRecordedOutcome(@TempDir Path dir) {
        FakeGateway gateway = new FakeGateway();
        ExchangeService service = service(gateway, dir);
        ExchangeParams params = params("mppe_abcdefgh", 10, 50_000L);

        ExchangeOutcome outcome = service.execute(params, params.paramsHash());
        assertEquals(ExchangeOutcome.COMPLETED, outcome.status());
        assertEquals(10, outcome.puffishBalance());
        assertEquals(51_000L, gateway.xp);

        ExchangeOutcome replay = service.execute(params, params.paramsHash());
        assertEquals(ExchangeOutcome.COMPLETED, replay.status());
        assertEquals(1, gateway.deductCalls);
        assertEquals(1, gateway.grantCalls);
    }

    @Test
    void journalSurvivesServiceRecreation(@TempDir Path dir) {
        FakeGateway gateway = new FakeGateway();
        ExchangeParams params = params("mppe_abcdefgh", 10, 50_000L);
        service(gateway, dir).execute(params, params.paramsHash());

        ExchangeOutcome status = service(gateway, dir).status(params.exchangeId(), params.paramsHash());
        assertEquals(ExchangeOutcome.COMPLETED, status.status());
    }

    @Test
    void insufficientBalanceFailsWithoutDeducting(@TempDir Path dir) {
        FakeGateway gateway = new FakeGateway();
        gateway.balance = 5;
        ExchangeService service = service(gateway, dir);
        ExchangeParams params = params("mppe_abcdefgh", 10, 50_000L);

        ExchangeOutcome outcome = service.execute(params, params.paramsHash());
        assertEquals(ExchangeOutcome.FAILED, outcome.status());
        assertEquals("insufficient_balance", outcome.errorCode());
        assertEquals(5, outcome.puffishBalance());
        assertEquals(0, gateway.deductCalls);
        assertEquals(0, gateway.grantCalls);
    }

    @Test
    void offlinePlayerFailsWithoutDeducting(@TempDir Path dir) {
        FakeGateway gateway = new FakeGateway();
        gateway.lookup = ExchangeGateway.PlayerLookup.OFFLINE;
        ExchangeService service = service(gateway, dir);
        ExchangeParams params = params("mppe_abcdefgh", 10, 50_000L);

        ExchangeOutcome outcome = service.execute(params, params.paramsHash());
        assertEquals(ExchangeOutcome.FAILED, outcome.status());
        assertEquals("player_offline", outcome.errorCode());
        assertEquals(0, gateway.deductCalls);
    }

    @Test
    void grantFailureRefundsTheDeduction(@TempDir Path dir) {
        FakeGateway gateway = new FakeGateway();
        gateway.failGrant = true;
        ExchangeService service = service(gateway, dir);
        ExchangeParams params = params("mppe_abcdefgh", 10, 50_000L);

        ExchangeOutcome outcome = service.execute(params, params.paramsHash());
        assertEquals(ExchangeOutcome.REFUNDED, outcome.status());
        assertEquals("pmmo_grant_failed", outcome.errorCode());
        assertEquals(20, gateway.balance);
        assertEquals(1, gateway.restoreCalls);
    }

    @Test
    void refundFailureStaysProcessingForManualReconciliation(@TempDir Path dir) {
        FakeGateway gateway = new FakeGateway();
        gateway.failGrant = true;
        gateway.failRestore = true;
        ExchangeService service = service(gateway, dir);
        ExchangeParams params = params("mppe_abcdefgh", 10, 50_000L);

        ExchangeOutcome outcome = service.execute(params, params.paramsHash());
        assertEquals(ExchangeOutcome.PROCESSING, outcome.status());

        ExchangeOutcome status = service.status(params.exchangeId(), params.paramsHash());
        assertEquals(ExchangeOutcome.PROCESSING, status.status());
    }

    @Test
    void hashMismatchIsRejectedBeforeAnyGameCall(@TempDir Path dir) {
        FakeGateway gateway = new FakeGateway();
        ExchangeService service = service(gateway, dir);
        ExchangeParams params = params("mppe_abcdefgh", 10, 50_000L);

        ExchangeOutcome outcome = service.execute(params, "0".repeat(64));
        assertEquals(ExchangeOutcome.FAILED, outcome.status());
        assertEquals("params_hash_mismatch", outcome.errorCode());
        assertEquals(0, gateway.deductCalls);
        assertEquals(0, gateway.grantCalls);
    }

    @Test
    void replayWithDifferentParametersIsRejected(@TempDir Path dir) {
        FakeGateway gateway = new FakeGateway();
        ExchangeService service = service(gateway, dir);
        ExchangeParams first = params("mppe_abcdefgh", 10, 50_000L);
        service.execute(first, first.paramsHash());

        ExchangeParams second = params("mppe_abcdefgh", 5, 25_000L);
        ExchangeOutcome outcome = service.execute(second, second.paramsHash());
        assertEquals(ExchangeOutcome.FAILED, outcome.status());
        assertEquals("params_mismatch", outcome.errorCode());
        assertEquals(1, gateway.deductCalls);
    }

    @Test
    void statusOfUnknownIdIsNotFound(@TempDir Path dir) {
        ExchangeService service = service(new FakeGateway(), dir);
        ExchangeOutcome status = service.status("mppe_zzzzzzzz", "0".repeat(64));
        assertEquals(ExchangeOutcome.NOT_FOUND, status.status());
    }

    @Test
    void balanceReturnsEveryCategoryWithoutMutating(@TempDir Path dir) {
        FakeGateway gateway = new FakeGateway();
        gateway.byCategory = java.util.Map.of("combat", 12, "mining", 3);
        ExchangeService service = service(gateway, dir);

        ExchangeBalance balance = service.balance(PLAYER, "Steve");
        assertEquals(ExchangeBalance.BALANCE, balance.status());
        assertEquals(java.util.Map.of("combat", 12, "mining", 3), balance.balances());
        assertEquals(
                "IVRM_EXCHANGE {\"status\":\"balance\",\"username\":\"Steve\","
                        + "\"balances\":{\"combat\":12,\"mining\":3},\"errorCode\":null}",
                balance.toResponseLine());
        // Read-only: no deduction, refund, grant — and the
        // exchange journal is never written.
        assertEquals(0, gateway.deductCalls);
        assertEquals(0, gateway.restoreCalls);
        assertEquals(0, gateway.grantCalls);
        assertEquals(false, java.nio.file.Files.exists(dir.resolve("journal.json")));
    }

    @Test
    void balanceOfOfflinePlayerAnswersOffline(@TempDir Path dir) {
        FakeGateway gateway = new FakeGateway();
        gateway.lookup = ExchangeGateway.PlayerLookup.OFFLINE;
        ExchangeService service = service(gateway, dir);

        ExchangeBalance balance = service.balance(PLAYER, "Steve");
        assertEquals(ExchangeBalance.OFFLINE, balance.status());
        assertEquals(null, balance.balances());
        assertEquals(0, gateway.deductCalls);
        assertEquals(0, gateway.grantCalls);
    }

    @Test
    void balanceOfMismatchedPlayerFailsClosed(@TempDir Path dir) {
        FakeGateway gateway = new FakeGateway();
        gateway.lookup = ExchangeGateway.PlayerLookup.IDENTITY_MISMATCH;
        ExchangeService service = service(gateway, dir);

        ExchangeBalance balance = service.balance(PLAYER, "Steve");
        assertEquals(ExchangeBalance.FAILED, balance.status());
        assertEquals("player_identity_mismatch", balance.errorCode());
        assertEquals(null, balance.balances());
        assertEquals(0, gateway.deductCalls);
        assertEquals(0, gateway.grantCalls);
    }
}
