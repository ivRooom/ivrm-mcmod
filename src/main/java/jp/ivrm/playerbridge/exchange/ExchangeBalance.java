package jp.ivrm.playerbridge.exchange;

import java.util.Map;

/**
 * The machine-readable answer of the balance query
 * (ivrm-web #2686), rendered as one {@code IVRM_EXCHANGE
 * {...}} line like {@link ExchangeOutcome} so the agent
 * parses both with the same line protocol:
 *
 * <pre>
 * {"status":"balance","username":"...","balances":{"combat":12,"mining":3},"errorCode":null}
 * {"status":"offline","username":"...","balances":null,"errorCode":null}
 * {"status":"failed","username":"...","balances":null,"errorCode":"player_identity_mismatch"}
 * </pre>
 *
 * <p>The query is read-only: it never deducts, grants or
 * journals. Balances are keyed by the API's category ids
 * ({@link ExchangeParams#SOURCE_CATEGORIES}) in that
 * order.</p>
 */
public record ExchangeBalance(
        String username,
        String status,
        Map<String, Integer> balances,
        String errorCode) {

    public static final String BALANCE = "balance";
    public static final String OFFLINE = "offline";
    public static final String FAILED = "failed";

    public String toJson() {
        StringBuilder json = new StringBuilder(96);
        json.append("{\"status\":").append(ExchangeOutcome.quoted(status));
        json.append(",\"username\":").append(ExchangeOutcome.quoted(username));
        json.append(",\"balances\":");
        if (balances == null) {
            json.append("null");
        } else {
            json.append('{');
            boolean first = true;
            for (String category : ExchangeParams.SOURCE_CATEGORIES) {
                Integer pointsLeft = balances.get(category);
                if (pointsLeft == null) {
                    continue;
                }
                if (!first) {
                    json.append(',');
                }
                first = false;
                json.append(ExchangeOutcome.quoted(category))
                        .append(':')
                        .append(pointsLeft);
            }
            json.append('}');
        }
        json.append(",\"errorCode\":").append(ExchangeOutcome.quoted(errorCode));
        return json.append('}').toString();
    }

    public String toResponseLine() {
        return "IVRM_EXCHANGE " + toJson();
    }
}
