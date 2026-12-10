package jp.ivrm.playerbridge.exchange;

/**
 * The machine-readable outcome of an exchange command,
 * rendered as one {@code IVRM_EXCHANGE {...}} line for the
 * agent to parse (ivrm-web #2563 S2). Field values are
 * pattern-constrained (ids, hashes, status words, error
 * codes) or length-bounded plain text, so the JSON is built
 * by hand with escaping for the free-text message only.
 */
public record ExchangeOutcome(
        String exchangeId,
        String paramsHash,
        String status,
        Integer puffishBalance,
        String errorCode,
        String errorMessage) {

    public static final String COMPLETED = "completed";
    public static final String FAILED = "failed";
    public static final String REFUNDED = "refunded";
    public static final String PROCESSING = "processing";
    public static final String NOT_FOUND = "not_found";

    public boolean isTerminal() {
        return COMPLETED.equals(status) || FAILED.equals(status) || REFUNDED.equals(status);
    }

    public String toJson() {
        StringBuilder json = new StringBuilder(160);
        json.append("{\"exchangeId\":").append(quoted(exchangeId));
        json.append(",\"paramsHash\":").append(quoted(paramsHash));
        json.append(",\"status\":").append(quoted(status));
        json.append(",\"puffishBalance\":")
                .append(puffishBalance == null ? "null" : puffishBalance.toString());
        json.append(",\"errorCode\":").append(quoted(errorCode));
        json.append(",\"errorMessage\":").append(quoted(errorMessage));
        return json.append('}').toString();
    }

    public String toResponseLine() {
        return "IVRM_EXCHANGE " + toJson();
    }

    private static String quoted(String value) {
        if (value == null) {
            return "null";
        }
        StringBuilder out = new StringBuilder(value.length() + 2);
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
