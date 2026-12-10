package jp.ivrm.playerbridge.exchange;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonSyntaxException;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The mod-side exchange journal (ivrm-web #2563 S2): one
 * record per exchange id, persisted as a single JSON file
 * under the module's config directory.
 *
 * <p>The service writes a {@code processing} record and
 * persists it BEFORE touching any game state, and persists
 * the terminal record before answering, so a server crash
 * can never leave a conversion unrecorded: after a restart
 * the status command answers from this file, and a
 * {@code processing} record is reported as-is (unknown
 * outcome — the caller must not retry or refund it
 * blindly). Writes are staged to a sibling temp file and
 * renamed atomically, the same posture as
 * PeriodQuestFileStore.</p>
 *
 * <p>All access is synchronized; the command layer only
 * ever runs on the server thread, but the journal does not
 * rely on that.</p>
 */
public final class ExchangeJournal {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String TEMP_SUFFIX = ".ivrm-tmp";

    private final Path journalFile;
    private final Logger logger;
    private final Map<String, ExchangeOutcome> records = new LinkedHashMap<>();
    private boolean loaded;

    public ExchangeJournal(Path journalFile, Logger logger) {
        this.journalFile = journalFile.toAbsolutePath().normalize();
        this.logger = logger;
    }

    public synchronized ExchangeOutcome get(String exchangeId) {
        ensureLoaded();
        return records.get(exchangeId);
    }

    /** Records (or replaces) an outcome and persists it before returning. */
    public synchronized void put(ExchangeOutcome outcome) throws IOException {
        ensureLoaded();
        records.put(outcome.exchangeId(), outcome);
        persist();
    }

    private void ensureLoaded() {
        if (loaded) {
            return;
        }
        loaded = true;
        if (!Files.isRegularFile(journalFile)) {
            return;
        }
        try {
            String body = Files.readString(journalFile, StandardCharsets.UTF_8);
            JournalFile parsed = GSON.fromJson(body, JournalFile.class);
            if (parsed != null && parsed.records != null) {
                for (Entry entry : parsed.records) {
                    if (entry != null && entry.exchangeId != null && entry.status != null) {
                        records.put(entry.exchangeId, entry.toOutcome());
                    }
                }
            }
        } catch (IOException | JsonSyntaxException exception) {
            // A corrupt journal must fail closed: keep the
            // records read so far (possibly none) and log by
            // type only; exchange commands will answer
            // not_found / processing conservatively.
            logger.error(
                    "IVRM Exchange journal could not be read and starts empty: reasonType={}",
                    exception.getClass().getSimpleName());
            records.clear();
        }
    }

    private void persist() throws IOException {
        Path parent = journalFile.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        JournalFile file = new JournalFile();
        file.version = 1;
        file.records = records.values().stream().map(Entry::from).toList();
        Path temp = journalFile.resolveSibling(journalFile.getFileName() + TEMP_SUFFIX);
        Files.writeString(temp, GSON.toJson(file), StandardCharsets.UTF_8);
        try {
            Files.move(temp, journalFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(temp, journalFile, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static final class JournalFile {
        int version;
        java.util.List<Entry> records;
    }

    private static final class Entry {
        String exchangeId;
        String paramsHash;
        String status;
        Integer puffishBalance;
        String errorCode;
        String errorMessage;

        static Entry from(ExchangeOutcome outcome) {
            Entry entry = new Entry();
            entry.exchangeId = outcome.exchangeId();
            entry.paramsHash = outcome.paramsHash();
            entry.status = outcome.status();
            entry.puffishBalance = outcome.puffishBalance();
            entry.errorCode = outcome.errorCode();
            entry.errorMessage = outcome.errorMessage();
            return entry;
        }

        ExchangeOutcome toOutcome() {
            return new ExchangeOutcome(
                    exchangeId, paramsHash, status, puffishBalance, errorCode, errorMessage);
        }
    }
}
