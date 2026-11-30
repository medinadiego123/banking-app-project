package com.revature.bank.dao;

import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Sorts.*;

import com.mongodb.MongoException;
import com.mongodb.client.*;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.ReturnDocument;
import com.revature.bank.model.Models.*;
import com.revature.bank.service.BankException;
import com.revature.bank.service.ConflictException;

import org.bson.Document;
import org.bson.conversions.Bson;

import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;

/** Stores published notes, private drafts, and employee activity. Published notes/logs are permanent. */
public final class MongoRecordsDao implements NoteDao, ActivityDao {
    private final MongoCollection<Document> notes, logs;

    public MongoRecordsDao(MongoDatabase database) {
        notes = database.getCollection("account_notes");
        logs = database.getCollection("activity_logs");
    }

    // 1. DRIVER ERRORS AND INITIALIZATION
    // Turn MongoDB-specific failures into messages the service and interface can handle.
    private <T> T call(Supplier<T> action) {
        try {
            return action.get();
        } catch (MongoException e) {
            if (e instanceof com.mongodb.MongoWriteException write
                    && write.getError().getCode() == 11000)
                throw new BankException(
                        "This note or flag resolution already exists. Refresh to see the current"
                                + " record.",
                        e);
            throw new BankException(
                    "Notes/activity database unavailable or write rejected. Banking balances are"
                            + " unchanged by this failure.",
                    e);
        }
    }

    // Indexes help MongoDB find matching notes and logs without scanning every document.
    public void initializeIndexes() {
        call(
                () -> {
                    migrateLegacyNotes();
                    for (Document index : notes.listIndexes()) {
                        if (index.get("key", Document.class).containsKey("category"))
                            notes.dropIndex(index.getString("name"));
                    }
                    // MongoDB indexes each value in this array: this is a multikey index.
                    notes.createIndex(new Document("tags", 1));
                    notes.createIndex(new Document("accountId", 1).append("createdAt", -1));
                    notes.createIndex(
                            new Document("accountId", 1)
                                    .append("tags", 1)
                                    .append("employeeId", 1)
                                    .append("createdAt", -1));
                    notes.createIndex(new Document("tags", 1).append("createdAt", -1));
                    notes.createIndex(
                            new Document("state", 1)
                                    .append("employeeId", 1)
                                    .append("updatedAt", -1));
                    notes.createIndex(
                            new Document("resolvesNoteId", 1),
                            new IndexOptions()
                                    .unique(true)
                                    .partialFilterExpression(exists("resolvesNoteId", true)));
                    logs.createIndex(new Document("accountId", 1).append("createdAt", -1));
                    logs.createIndex(
                            new Document("employeeId", 1)
                                    .append("action", 1)
                                    .append("createdAt", -1));
                    logs.createIndex(new Document("customerId", 1).append("createdAt", -1));
                    return null;
                });
    }

    /**
     * Upgrade old category-based records without altering text, author, IDs, or dates. Compare the
     * old category/tags before writing so a concurrent edit is never overwritten. Restart
     * initialization if another process edits a legacy record during migration.
     */
    private void migrateLegacyNotes() {
        try (var cursor = notes.find(exists("category", true)).iterator()) {
            while (cursor.hasNext()) {
                Document old = cursor.next();
                List<String> tags = new ArrayList<>(old.getList("tags", String.class, List.of()));
                tags.removeIf(t -> t == null || t.isBlank());
                String category = old.getString("category");
                tags.add(
                        "FLAG_RESOLUTION".equals(category)
                                ? "resolved"
                                : category == null
                                        ? "general"
                                        : category.toLowerCase(Locale.ROOT).replace('_', '-'));
                // Old optional labels can exceed the new input-count limit; normalize separately.
                Set<String> clean = new LinkedHashSet<>();
                for (String tag : tags)
                    clean.addAll(com.revature.bank.service.Validation.tags(List.of(tag), true));
                Bson same =
                        and(
                                eq("_id", old.get("_id")),
                                eq("category", category),
                                old.containsKey("tags")
                                        ? eq("tags", old.get("tags"))
                                        : exists("tags", false));
                Document update =
                        new Document("$set", new Document("tags", List.copyOf(clean)))
                                .append("$unset", new Document("category", ""));
                if ("DRAFT".equals(old.getString("state"))) {
                    same = and(same, eq("revision", old.get("revision")), eq("state", "DRAFT"));
                    update.append("$inc", new Document("revision", 1L));
                }
                if (notes.updateOne(same, update).getMatchedCount() != 1)
                    throw new ConflictException(
                            "Legacy note changed during migration. Retry initialization.");
            }
        }
    }

    @Override
    public List<String> distinctTags() {
        // Draft tags are private and must never leak through suggestions.
        return call(
                () -> {
                    List<String> result =
                            notes.distinct("tags", published(), String.class)
                                    .into(new ArrayList<>());
                    Collections.sort(result);
                    return List.copyOf(result);
                });
    }

    // 2. DOCUMENT MAPPING
    // Convert Java values to MongoDB fields. SQL IDs stay numeric and UUIDs become strings.
    private static Document noteDocument(AccountNote n) {
        Document d =
                new Document("_id", n.id().toString())
                        .append("accountId", n.accountId())
                        .append("employeeId", n.employeeId())
                        .append("text", n.text())
                        .append("createdAt", Date.from(n.createdAt()))
                        .append("tags", n.tags());
        if (n.transactionId() != null) d.append("transactionId", n.transactionId().toString());
        if (n.resolvesNoteId() != null) d.append("resolvesNoteId", n.resolvesNoteId().toString());
        return d;
    }

    private static Bson published() {
        return ne("state", "DRAFT");
    } // Includes immutable legacy notes.

    private static Bson editable(UUID id, long employee, long revision) {
        return and(
                eq("_id", id.toString()),
                eq("employeeId", employee),
                eq("state", "DRAFT"),
                eq("revision", revision));
    }

    private static ConflictException changedDraft() {
        return new ConflictException(
                "Draft changed, was deleted, or is already published. Refresh and try again.");
    }

    @Override
    // 3. PUBLISHED NOTES AND PRIVATE DRAFTS
    // Published notes are inserted as permanent records. Only DRAFT records have edit/delete APIs.
    public void append(AccountNote n) {
        call(
                () -> {
                    notes.insertOne(noteDocument(n).append("state", "PUBLISHED"));
                    return null;
                });
    }

    @Override
    // A draft is private, unfinished work. Published notes use a separate state.
    public void createDraft(NoteDraft draft) {
        call(
                () -> {
                    notes.insertOne(
                            noteDocument(draft.note())
                                    .append("state", "DRAFT")
                                    .append("revision", draft.revision())
                                    .append("updatedAt", Date.from(draft.updatedAt())));
                    return null;
                });
    }

    private static NoteDraft draftRow(Document d) {
        return new NoteDraft(noteRow(d), d.getLong("revision"), d.getDate("updatedAt").toInstant());
    }

    @Override
    public Optional<NoteDraft> draft(UUID id) {
        return call(
                () ->
                        Optional.ofNullable(
                                        notes.find(
                                                        and(
                                                                eq("_id", id.toString()),
                                                                eq("state", "DRAFT")))
                                                .first())
                                .map(MongoRecordsDao::draftRow));
    }

    @Override
    public List<NoteDraft> drafts(long employee, Long account) {
        return call(
                () -> {
                    List<Bson> filters =
                            new ArrayList<>(
                                    List.of(eq("state", "DRAFT"), eq("employeeId", employee)));
                    if (account != null) filters.add(eq("accountId", account));
                    return notes.find(and(filters))
                            .sort(orderBy(descending("updatedAt"), ascending("_id")))
                            .map(MongoRecordsDao::draftRow)
                            .into(new ArrayList<>());
                });
    }

    @Override
    public void updateDraft(NoteDraft draft, long expectedRevision) {
        call(
                () -> {
                    Document replacement =
                            noteDocument(draft.note())
                                    .append("state", "DRAFT")
                                    .append("revision", draft.revision())
                                    .append("updatedAt", Date.from(draft.updatedAt()));
                    if (notes.replaceOne(
                                            editable(
                                                    draft.note().id(),
                                                    draft.note().employeeId(),
                                                    expectedRevision),
                                            replacement)
                                    .getMatchedCount()
                            != 1) throw changedDraft();
                    return null;
                });
    }

    @Override
    public void deleteDraft(UUID id, long employee, long expectedRevision) {
        call(
                () -> {
                    if (notes.deleteOne(editable(id, employee, expectedRevision)).getDeletedCount()
                            != 1) throw changedDraft();
                    return null;
                });
    }

    @Override
    // Publish only the matching author/version while it is still a draft.
    // One atomic update prevents two competing requests from publishing the same draft twice.
    public AccountNote publishDraft(
            UUID id, long employee, long expectedRevision, Instant publishedAt) {
        return call(
                () -> {
                    Document d =
                            notes.findOneAndUpdate(
                                    editable(id, employee, expectedRevision),
                                    new Document(
                                                    "$set",
                                                    new Document("state", "PUBLISHED")
                                                            .append(
                                                                    "createdAt",
                                                                    Date.from(publishedAt)))
                                            .append(
                                                    "$unset",
                                                    new Document("revision", "")
                                                            .append("updatedAt", "")),
                                    new FindOneAndUpdateOptions()
                                            .returnDocument(ReturnDocument.AFTER));
                    if (d == null) throw changedDraft();
                    return noteRow(d);
                });
    }

    @Override
    // 4. EMPLOYEE ACTIVITY LOGS
    // Record who acted, what happened, the affected IDs, and the time.
    public void append(ActivityLog l) {
        call(
                () -> {
                    logs.insertOne(
                            new Document("_id", l.id().toString())
                                    .append("employeeId", l.employeeId())
                                    .append("action", l.action().name())
                                    .append("accountId", l.accountId())
                                    .append("customerId", l.customerId())
                                    .append("createdAt", Date.from(l.createdAt()))
                                    .append("details", l.details()));
                    return null;
                });
    }

    private static UUID uuid(Document d, String key) {
        return d.getString(key) == null ? null : UUID.fromString(d.getString(key));
    }

    private static AccountNote noteRow(Document d) {
        return new AccountNote(
                uuid(d, "_id"),
                d.getLong("accountId"),
                d.getLong("employeeId"),
                d.getString("text"),
                d.getDate("createdAt").toInstant(),
                uuid(d, "transactionId"),
                d.getList("tags", String.class, List.of()),
                uuid(d, "resolvesNoteId"));
    }

    private static ActivityLog logRow(Document d) {
        return new ActivityLog(
                uuid(d, "_id"),
                d.getLong("employeeId"),
                Action.valueOf(d.getString("action")),
                d.getLong("accountId"),
                d.getLong("customerId"),
                d.getDate("createdAt").toInstant(),
                d.getString("details"));
    }

    private static void dates(List<Bson> filters, Instant from, Instant to) {
        if (from != null) filters.add(gte("createdAt", Date.from(from)));
        if (to != null) filters.add(lte("createdAt", Date.from(to)));
    }

    @Override
    public Optional<AccountNote> note(UUID id) {
        return call(
                () ->
                        Optional.ofNullable(
                                        notes.find(and(eq("_id", id.toString()), published()))
                                                .first())
                                .map(MongoRecordsDao::noteRow));
    }

    @Override
    // 5. SEARCH
    // Combine optional account/tag/author/date filters while always excluding private drafts.
    public List<AccountNote> notes(Long account, NoteFilter filter) {
        return call(
                () -> {
                    List<Bson> filters = new ArrayList<>();
                    if (account != null) filters.add(eq("accountId", account));
                    filters.add(published());
                    // ANY matches at least one label; ALL requires every requested label.
                    if (!filter.tags().isEmpty())
                        filters.add(
                                filter.match() == TagMatch.ALL
                                        ? all("tags", filter.tags())
                                        : in("tags", filter.tags()));
                    if (filter.author() != null) filters.add(eq("employeeId", filter.author()));
                    dates(filters, filter.from(), filter.to());
                    return notes.find(and(filters))
                            .sort(orderBy(descending("createdAt"), ascending("_id")))
                            .map(MongoRecordsDao::noteRow)
                            .into(new ArrayList<>());
                });
    }

    @Override
    // 6. OPEN REVIEWS
    // Collect specifically resolved note IDs, then find accounts with any remaining flagged note.
    public List<Long> openFlagAccounts() {
        return call(
                () -> {
                    Set<String> resolved = new HashSet<>();
                    try (var cursor =
                            notes.find(
                                            and(
                                                    exists("resolvesNoteId", true),
                                                    eq("tags", "resolved"),
                                                    published()))
                                    .iterator()) {
                        while (cursor.hasNext())
                            resolved.add(cursor.next().getString("resolvesNoteId"));
                    }
                    Set<Long> accounts = new TreeSet<>();
                    try (var cursor =
                            notes.find(and(eq("tags", "suspicious-activity"), published()))
                                    .iterator()) {
                        while (cursor.hasNext()) {
                            Document d = cursor.next();
                            if (!resolved.contains(d.getString("_id")))
                                accounts.add(d.getLong("accountId"));
                        }
                    }
                    return List.copyOf(accounts);
                });
    }

    @Override
    public List<ActivityLog> logs(long account, LogFilter filter) {
        return call(
                () -> {
                    List<Bson> filters = new ArrayList<>();
                    filters.add(eq("accountId", account));
                    if (filter.employee() != null) filters.add(eq("employeeId", filter.employee()));
                    if (filter.action() != null) filters.add(eq("action", filter.action().name()));
                    dates(filters, filter.from(), filter.to());
                    return logs.find(and(filters))
                            .sort(orderBy(descending("createdAt"), ascending("_id")))
                            .map(MongoRecordsDao::logRow)
                            .into(new ArrayList<>());
                });
    }
}
