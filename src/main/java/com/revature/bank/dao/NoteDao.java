package com.revature.bank.dao;

import com.revature.bank.model.Models.*;

import java.util.*;

/**
 * Note storage operations. Published notes stay permanent and private drafts use revision-checked
 * edits.
 */
public interface NoteDao {
    void append(AccountNote note);

    void createDraft(NoteDraft draft);

    Optional<NoteDraft> draft(UUID id);

    List<NoteDraft> drafts(long employeeId, Long accountId);

    void updateDraft(NoteDraft draft, long expectedRevision);

    void deleteDraft(UUID id, long employeeId, long expectedRevision);

    AccountNote publishDraft(
            UUID id, long employeeId, long expectedRevision, java.time.Instant publishedAt);

    Optional<AccountNote> note(UUID id);

    // A null account searches published notes across all accounts.
    List<AccountNote> notes(Long accountId, NoteFilter filter);

    List<String> distinctTags();

    List<Long> openFlagAccounts();
}
