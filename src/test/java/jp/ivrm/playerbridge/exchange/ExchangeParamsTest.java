package jp.ivrm.playerbridge.exchange;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExchangeParamsTest {

    @Test
    void paramsHashMatchesTheAgentVector() {
        // The same canonical tuple the agent hashes in
        // puffish-pmmo-exchange.mjs (hashExchangeParams):
        // ["mppe_abcdefgh","00000000000000000000000000000001",
        //  "Steve","combat",10,"magic",50000]
        ExchangeParams params = ExchangeParams.parse(
                "mppe_abcdefgh",
                "00000000-0000-0000-0000-000000000001",
                "Steve",
                "combat",
                10,
                "magic",
                50_000L);
        assertEquals(
                "71bcfa4726b9c751358b3d9e1444ec12965e69a0ce3f7293df22f84d91e7cddc",
                params.paramsHash());
    }

    @Test
    void parseAcceptsUndashedUuidAndNormalizesIt() {
        ExchangeParams params = ExchangeParams.parse(
                "mppe_abcdefgh",
                "00000000000000000000000000000001",
                "Steve",
                "mining",
                1,
                "agility",
                5_000L);
        assertEquals("00000000000000000000000000000001", params.uuidHex());
    }

    @Test
    void parseRejectsContractViolations() {
        assertThrows(IllegalArgumentException.class, () -> ExchangeParams.parse(
                "bad", "00000000-0000-0000-0000-000000000001", "Steve", "combat", 10, "magic", 50_000L));
        assertThrows(IllegalArgumentException.class, () -> ExchangeParams.parse(
                "mppe_abcdefgh", "xyz", "Steve", "combat", 10, "magic", 50_000L));
        assertThrows(IllegalArgumentException.class, () -> ExchangeParams.parse(
                "mppe_abcdefgh", "00000000-0000-0000-0000-000000000001", "Steve", "farming", 10, "magic", 50_000L));
        assertThrows(IllegalArgumentException.class, () -> ExchangeParams.parse(
                "mppe_abcdefgh", "00000000-0000-0000-0000-000000000001", "Steve", "combat", 0, "magic", 0L));
        assertThrows(IllegalArgumentException.class, () -> ExchangeParams.parse(
                "mppe_abcdefgh", "00000000-0000-0000-0000-000000000001", "Steve", "combat", 10, "not_a_skill", 50_000L));
        // xpAmount must be points * a rate within bounds:
        // not divisible, and rate above the maximum.
        assertThrows(IllegalArgumentException.class, () -> ExchangeParams.parse(
                "mppe_abcdefgh", "00000000-0000-0000-0000-000000000001", "Steve", "combat", 10, "magic", 50_001L));
        assertThrows(IllegalArgumentException.class, () -> ExchangeParams.parse(
                "mppe_abcdefgh", "00000000-0000-0000-0000-000000000001", "Steve", "combat", 10, "magic", 10_000_010L));
    }

    @Test
    void outcomeRendersTheMachineReadableLine() {
        ExchangeOutcome outcome = new ExchangeOutcome(
                "mppe_abcdefgh", "abc", ExchangeOutcome.COMPLETED, 7, null, null);
        String line = outcome.toResponseLine();
        assertTrue(line.startsWith("IVRM_EXCHANGE {"));
        assertTrue(line.contains("\"status\":\"completed\""));
        assertTrue(line.contains("\"puffishBalance\":7"));
        assertTrue(line.contains("\"errorCode\":null"));
    }
}
